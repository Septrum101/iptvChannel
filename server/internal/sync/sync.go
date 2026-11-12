// Package sync periodically pulls channels and EPGs from the upstream source
// into the local store.
package sync

import (
	"context"
	"fmt"
	"sync"
	"time"

	log "github.com/sirupsen/logrus"

	"github.com/Septrum101/iptvChannel/internal/config"
	"github.com/Septrum101/iptvChannel/internal/model"
	"github.com/Septrum101/iptvChannel/internal/store"
)

// Source is the upstream contract implemented by the ysten client.
type Source interface {
	GetChannels(ctx context.Context) ([]model.Channel, error)
	GetEPGs(ctx context.Context, uuid string, start, end time.Time) ([]model.Program, error)
}

// Status is the sync state surfaced to the admin console.
type Status struct {
	Running        bool       `json:"running"`
	LastRun        *time.Time `json:"lastRun"`
	LastSuccess    *time.Time `json:"lastSuccess"`
	ChannelsSynced int        `json:"channelsSynced"`
	EpgDaysSynced  int        `json:"epgDaysSynced"`
	Errors         []string   `json:"errors"`
}

// Syncer orchestrates channel + EPG refreshes.
type Syncer struct {
	cfg  *config.Config
	src  Source
	st   *store.Store
	maxN int

	mu     sync.RWMutex
	status Status
}

// New creates a Syncer.
func New(cfg *config.Config, src Source, st *store.Store) *Syncer {
	return &Syncer{cfg: cfg, src: src, st: st, maxN: cfg.MaxConcurrent}
}

// Run performs one full sync. It is safe to call concurrently; a run while
// another one is in progress is skipped.
func (s *Syncer) Run() {
	s.run(context.Background())
}

// RefreshChannelDate pulls a single channel/day from upstream and updates the
// store. Used by the stale-while-revalidate EPG path so freshly-aired programs
// get their catchup URLs without waiting for the next full sync.
func (s *Syncer) RefreshChannelDate(uuid, date string) error {
	day, err := time.ParseInLocation("2006-01-02", date, time.Local)
	if err != nil {
		return fmt.Errorf("bad date %q: %w", date, err)
	}
	programs, err := s.src.GetEPGs(context.Background(), uuid, day, day)
	if err != nil {
		return err
	}
	var list []model.Program
	for _, p := range programs {
		if p.Date == date {
			list = append(list, p)
		}
	}
	if len(list) == 0 {
		return nil // upstream has nothing for that day (e.g. shopping channels)
	}
	return s.st.UpsertEPG(uuid, date, list)
}

// RunAsync triggers a sync in the background (manual refresh from admin UI).
func (s *Syncer) RunAsync() {
	go s.run(context.Background())
}

func (s *Syncer) run(ctx context.Context) {
	s.mu.Lock()
	if s.status.Running {
		s.mu.Unlock()
		log.Info("sync already running, skipping")
		return
	}
	s.status.Running = true
	now := time.Now()
	s.status.LastRun = &now
	s.status.Errors = nil
	s.mu.Unlock()

	defer func() {
		s.mu.Lock()
		s.status.Running = false
		s.mu.Unlock()
	}()

	started := time.Now()
	chCount, epgDays, errs := s.doSync(ctx)

	s.mu.Lock()
	s.status.ChannelsSynced = chCount
	s.status.EpgDaysSynced = epgDays
	s.status.Errors = errs
	// Some channels legitimately have no EPG upstream (COS-900), so a sync
	// counts as successful as soon as the channel list came through.
	if chCount > 0 {
		t := time.Now()
		s.status.LastSuccess = &t
	}
	s.mu.Unlock()

	log.Infof("sync finished in %s: channels=%d epgDays=%d errors=%d",
		time.Since(started).Round(time.Millisecond), chCount, epgDays, len(errs))
}

func (s *Syncer) doSync(ctx context.Context) (chCount, epgDays int, errs []string) {
	// 1. channels
	channels, err := s.src.GetChannels(ctx)
	if err != nil {
		errs = append(errs, fmt.Sprintf("channels: %v", err))
		return 0, 0, errs
	}
	if err := s.st.UpsertChannels(channels); err != nil {
		errs = append(errs, fmt.Sprintf("store channels: %v", err))
		return 0, 0, errs
	}
	chCount = len(channels)
	log.Infof("synced %d channels", chCount)

	// Reload from store so disabled channels keep their flag and custom names.
	stored, err := s.st.LoadChannels()
	if err != nil {
		errs = append(errs, fmt.Sprintf("load channels: %v", err))
		return chCount, 0, errs
	}

	// 2. EPG per channel: [today-daysBack, today+daysAhead]
	today := time.Now().Truncate(24 * time.Hour)
	start := today.AddDate(0, 0, -s.cfg.Source.EpgDaysBack)
	end := today.AddDate(0, 0, s.cfg.Source.EpgDaysAhead)

	var (
		mu       sync.Mutex
		daysSeen = map[string]bool{}
		sem      = make(chan struct{}, s.maxN)
		wg       sync.WaitGroup
	)

	for i := range stored {
		ch := stored[i]
		if !ch.Enabled {
			continue
		}
		wg.Add(1)
		go func() {
			defer wg.Done()

			sem <- struct{}{}
			defer func() { <-sem }()

			programs, err := s.src.GetEPGs(ctx, ch.UUID, start, end)
			if err != nil {
				log.WithError(err).WithField("channel", ch.Name).Debug("pglist failed")
				mu.Lock()
				if len(errs) < 20 {
					errs = append(errs, fmt.Sprintf("epg %s: %v", ch.Name, err))
				}
				mu.Unlock()
				return
			}

			byDate := map[string][]model.Program{}
			for _, p := range programs {
				byDate[p.Date] = append(byDate[p.Date], p)
			}
			for date, list := range byDate {
				if err := s.st.UpsertEPG(ch.UUID, date, list); err != nil {
					log.WithError(err).WithField("channel", ch.Name).Error("store epg failed")
				}
			}

			mu.Lock()
			for date := range byDate {
				daysSeen[date] = true
			}
			mu.Unlock()
		}()
	}
	wg.Wait()

	// 3. cleanup stale days
	if err := s.st.DeleteEPGBefore(start.AddDate(0, 0, -1).Format("2006-01-02")); err != nil {
		log.WithError(err).Warn("epg cleanup failed")
	}

	return chCount, len(daysSeen), errs
}

// Status returns a snapshot of the sync state.
func (s *Syncer) Status() Status {
	s.mu.RLock()
	defer s.mu.RUnlock()
	return s.status
}
