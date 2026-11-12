package ysten

import (
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"math/rand"
	"net/http"
	"os"
	"time"

	"github.com/go-resty/resty/v2"
	log "github.com/sirupsen/logrus"

	"github.com/Septrum101/iptvChannel/internal/model"
)

// Client talks to the ysten EPG platform.
// Authentication is weak by design: chlist/pglist only require the
// abilityString query parameter (verified by reverse engineering, see
// MyProjects/iptv/scripts/probe.py).
type Client struct {
	http          *resty.Client
	apiHost       string
	abilityString func() string
	snapshotPath  string
}

// New creates a ysten source client. ability returns the live abilityString
// so the admin console can change it without a restart.
func New(apiHost string, ability func() string, snapshotPath string) *Client {
	c := &Client{
		http: resty.New().
			// The ysten platform occasionally takes 10s+ per request;
			// a generous timeout beats frequent snapshot fallbacks.
			SetTimeout(45 * time.Second).
			SetRetryCount(1).
			SetRetryWaitTime(3*time.Second).
			SetHeader("Accept-Encoding", "gzip"),
		apiHost:       apiHost,
		abilityString: ability,
		snapshotPath:  snapshotPath,
	}
	return c
}

func (c *Client) ability() string {
	if c.abilityString != nil {
		return c.abilityString()
	}
	return ""
}

// GetChannels fetches the full channel list. If the upstream is unreachable
// it falls back to the local snapshot (if present) so the service can still
// boot during ISP outages.
func (c *Client) GetChannels(ctx context.Context) ([]model.Channel, error) {
	resp, err := c.http.R().
		SetContext(ctx).
		SetQueryParams(map[string]string{
			"templateId":    "",
			"abilityString": c.ability(),
			"random":        randomParam(),
		}).
		Get(c.apiHost + "chlist")
	if err != nil {
		if channels, sbErr := c.loadSnapshot(); sbErr == nil {
			log.Warnf("chlist request failed (%v), using snapshot with %d channels", err, len(channels))
			return channels, nil
		}
		return nil, fmt.Errorf("chlist request: %w", err)
	}
	if resp.StatusCode() != http.StatusOK {
		if channels, sbErr := c.loadSnapshot(); sbErr == nil {
			log.Warnf("chlist returned HTTP %d, using snapshot with %d channels", resp.StatusCode(), len(channels))
			return channels, nil
		}
		return nil, fmt.Errorf("chlist HTTP %d: %s", resp.StatusCode(), truncate(string(resp.Body()), 200))
	}

	channels, err := parseChlist(resp.Body())
	if err != nil {
		if channels, sbErr := c.loadSnapshot(); sbErr == nil {
			log.Warnf("%v, using snapshot with %d channels", err, len(channels))
			return channels, nil
		}
		return nil, err
	}

	// Persist a snapshot for future fallbacks.
	if c.snapshotPath != "" {
		if wErr := os.WriteFile(c.snapshotPath, resp.Body(), 0o600); wErr != nil {
			log.WithError(wErr).Debug("write chlist snapshot failed")
		}
	}

	return channels, nil
}

// GetEPGs fetches programs of one channel covering [start, end] (max 14 days).
// Dates are sent in the upstream's non-zero-padded format (2026-11-5).
func (c *Client) GetEPGs(ctx context.Context, uuid string, start, end time.Time) ([]model.Program, error) {
	resp, err := c.http.R().
		SetContext(ctx).
		SetQueryParams(map[string]string{
			"uuid":          uuid,
			"startDate":     start.Format("2006-1-2"),
			"endDate":       end.Format("2006-1-2"),
			"abilityString": c.ability(),
		}).
		Get(c.apiHost + "pglist")
	if err != nil {
		return nil, fmt.Errorf("pglist %s request: %w", uuid, err)
	}
	if resp.StatusCode() != http.StatusOK {
		return nil, fmt.Errorf("pglist %s HTTP %d: %s", uuid, resp.StatusCode(), truncate(string(resp.Body()), 200))
	}

	programs, err := parsePglist(resp.Body(), uuid)
	if err != nil {
		return nil, fmt.Errorf("pglist %s: %w", uuid, err)
	}
	return programs, nil
}

func (c *Client) loadSnapshot() ([]model.Channel, error) {
	if c.snapshotPath == "" {
		return nil, errors.New("no snapshot path configured")
	}
	body, err := os.ReadFile(c.snapshotPath)
	if err != nil {
		return nil, err
	}
	return parseChlist(body)
}

func decodeJSON(body []byte, v any) error {
	dec := json.NewDecoder(bytes.NewReader(body))
	return dec.Decode(v)
}

func randomParam() string {
	return fmt.Sprintf("0.%d", rand.Int63n(1_000_000_000))
}

func truncate(s string, n int) string {
	if len(s) <= n {
		return s
	}
	return s[:n] + "..."
}
