// Package proxy implements the video proxy core: a built-in udpxy
// (RTP multicast → HTTP MPEG-TS) and an HLS catchup proxy.
package proxy

import (
	"sync"
	"sync/atomic"
	"time"

	log "github.com/sirupsen/logrus"
)

// SessionKind distinguishes live streams from HLS downloads.
type SessionKind string

const (
	KindLive SessionKind = "live"
	KindHls  SessionKind = "hls"
)

// Session tracks one active proxy client.
type Session struct {
	ID         string      `json:"id"`
	Kind       SessionKind `json:"kind"`
	ClientIP   string      `json:"clientIP"`
	Target     string      `json:"target"`
	Channel    string      `json:"channel"`
	TokenID    int64       `json:"tokenId"`
	StartedAt  time.Time   `json:"startedAt"`

	bytes      atomic.Int64
	lastActive atomic.Int64

	cancelOnce sync.Once
	done       chan struct{}
}

// Done is closed when the session is cancelled (e.g. the same device starts
// watching another channel); stream handlers select on it to stop serving.
func (s *Session) Done() <-chan struct{} { return s.done }

func (s *Session) cancel() {
	s.cancelOnce.Do(func() { close(s.done) })
}

// Bytes returns the total bytes served to this session.
func (s *Session) Bytes() int64 { return s.bytes.Load() }

// LastActive returns the unix time of the last write.
func (s *Session) LastActive() time.Time { return time.Unix(s.lastActive.Load(), 0) }

func (s *Session) addBytes(n int64) {
	s.bytes.Add(n)
	s.lastActive.Store(time.Now().Unix())
}

// Manager keeps track of active proxy sessions.
type Manager struct {
	mu       sync.RWMutex
	sessions map[string]*Session
	nextID   atomic.Int64
}

// NewManager creates a session manager.
func NewManager() *Manager {
	return &Manager{sessions: make(map[string]*Session)}
}

// Start registers a new session.
func (m *Manager) Start(kind SessionKind, clientIP, target, channel string, tokenID int64) *Session {
	s := &Session{
		ID:        time.Now().Format("20060102150405") + "-" + itoa(m.nextID.Add(1)),
		Kind:      kind,
		ClientIP:  clientIP,
		Target:    target,
		Channel:   channel,
		TokenID:   tokenID,
		StartedAt: time.Now(),
		done:      make(chan struct{}),
	}
	s.lastActive.Store(time.Now().Unix())

	m.mu.Lock()
	m.sessions[s.ID] = s
	m.mu.Unlock()
	return s
}

// CloseByToken cancels all sessions of one kind belonging to a device token
// and returns how many were cancelled. Used when the device starts watching
// another channel: the previous live stream is cut immediately even if its
// TCP connection lingers (e.g. a tunnel swallowed the RST), which otherwise
// keeps streaming into a dead peer and starves the new stream of bandwidth.
func (m *Manager) CloseByToken(tokenID int64, kind SessionKind) int {
	if tokenID == 0 {
		return 0
	}
	m.mu.RLock()
	var victims []*Session
	for _, s := range m.sessions {
		if s.TokenID == tokenID && s.Kind == kind {
			victims = append(victims, s)
		}
	}
	m.mu.RUnlock()

	for _, s := range victims {
		log.Infof("kick: closing session %s (%s %s) of token %d", s.ID, s.Kind, s.Target, tokenID)
		s.cancel()
		m.mu.Lock()
		delete(m.sessions, s.ID)
		m.mu.Unlock()
	}
	return len(victims)
}

// ActiveChannels returns the distinct channel names that currently have live
// sessions. Used to prioritize EPG catchup refreshes for channels people are
// actually watching.
func (m *Manager) ActiveChannels() []string {
	m.mu.RLock()
	defer m.mu.RUnlock()
	seen := make(map[string]bool)
	for _, s := range m.sessions {
		if s.Kind == KindLive && s.Channel != "" {
			seen[s.Channel] = true
		}
	}
	out := make([]string, 0, len(seen))
	for name := range seen {
		out = append(out, name)
	}
	return out
}

// Close removes a session.
func (m *Manager) Close(s *Session) {
	m.mu.Lock()
	delete(m.sessions, s.ID)
	m.mu.Unlock()
}

// SessionInfo is a lock-free snapshot of a session for API responses.
type SessionInfo struct {
	ID         string      `json:"id"`
	Kind       SessionKind `json:"kind"`
	ClientIP   string      `json:"clientIP"`
	Target     string      `json:"target"`
	Channel    string      `json:"channel"`
	TokenID    int64       `json:"tokenId"`
	StartedAt  time.Time   `json:"startedAt"`
	LastActive time.Time   `json:"lastActive"`
	Bytes      int64       `json:"bytes"`
}

func (s *Session) info() SessionInfo {
	return SessionInfo{
		ID:         s.ID,
		Kind:       s.Kind,
		ClientIP:   s.ClientIP,
		Target:     s.Target,
		Channel:    s.Channel,
		TokenID:    s.TokenID,
		StartedAt:  s.StartedAt,
		LastActive: s.LastActive(),
		Bytes:      s.Bytes(),
	}
}

// List snapshots the active sessions.
func (m *Manager) List() []SessionInfo {
	m.mu.RLock()
	defer m.mu.RUnlock()

	out := make([]SessionInfo, 0, len(m.sessions))
	for _, s := range m.sessions {
		out = append(out, s.info())
	}
	return out
}

// Count returns the number of active sessions.
func (m *Manager) Count() int {
	m.mu.RLock()
	defer m.mu.RUnlock()
	return len(m.sessions)
}

func itoa(v int64) string {
	if v == 0 {
		return "0"
	}
	var buf [20]byte
	i := len(buf)
	for v > 0 {
		i--
		buf[i] = byte('0' + v%10)
		v /= 10
	}
	return string(buf[i:])
}
