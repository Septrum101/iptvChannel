// Package store provides the SQLite persistence layer.
package store

import (
	"strings"
	"math/big"
	"context"
	"crypto/rand"
	"crypto/sha256"
	"database/sql"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"os"
	"path/filepath"
	"time"

	_ "modernc.org/sqlite"

	"github.com/Septrum101/iptvChannel/internal/model"
)

// Store wraps the SQLite database.
type Store struct {
	db *sql.DB
}

// Open creates/opens the database at path and runs migrations.
func Open(path string) (*Store, error) {
	if err := os.MkdirAll(filepath.Dir(path), 0o755); err != nil {
		return nil, fmt.Errorf("create data dir: %w", err)
	}

	dsn := "file:" + path + "?_pragma=journal_mode(WAL)&_pragma=busy_timeout(5000)&_pragma=foreign_keys(1)"
	db, err := sql.Open("sqlite", dsn)
	if err != nil {
		return nil, fmt.Errorf("open sqlite: %w", err)
	}
	// modernc.org/sqlite is happiest with a single writer connection.
	db.SetMaxOpenConns(1)

	s := &Store{db: db}
	if err := s.migrate(); err != nil {
		_ = db.Close()
		return nil, err
	}
	return s, nil
}

// Close closes the database.
func (s *Store) Close() error {
	return s.db.Close()
}

func (s *Store) migrate() error {
	_, err := s.db.Exec(`
CREATE TABLE IF NOT EXISTS channels (
	uuid            TEXT PRIMARY KEY,
	name            TEXT NOT NULL,
	custom_name     TEXT NOT NULL DEFAULT '',
	num             TEXT NOT NULL DEFAULT '',
	category        TEXT NOT NULL DEFAULT '',
	multicast_host  TEXT NOT NULL DEFAULT '',
	resolutions     TEXT NOT NULL DEFAULT '[]',
	timeshift_alias TEXT NOT NULL DEFAULT '',
	is_show_back    INTEGER NOT NULL DEFAULT 0,
	sort_num        INTEGER NOT NULL DEFAULT 0,
	enabled         INTEGER NOT NULL DEFAULT 1,
	updated_at      INTEGER NOT NULL DEFAULT 0
);
CREATE TABLE IF NOT EXISTS epg (
	channel_uuid TEXT NOT NULL,
	date         TEXT NOT NULL,
	programs     TEXT NOT NULL,
	PRIMARY KEY (channel_uuid, date)
);
CREATE TABLE IF NOT EXISTS pairings (
	code        TEXT PRIMARY KEY,
	plaintext   TEXT NOT NULL,
	name        TEXT NOT NULL,
	expires_at  INTEGER NOT NULL
);
CREATE TABLE IF NOT EXISTS epg_refresh (
	channel_uuid TEXT NOT NULL,
	date         TEXT NOT NULL,
	updated_at   INTEGER NOT NULL,
	PRIMARY KEY (channel_uuid, date)
);
CREATE TABLE IF NOT EXISTS tokens (
	id           INTEGER PRIMARY KEY AUTOINCREMENT,
	name         TEXT NOT NULL,
	hash         TEXT NOT NULL UNIQUE,
	created_at   INTEGER NOT NULL,
	last_used_at INTEGER,
	revoked      INTEGER NOT NULL DEFAULT 0
);
CREATE TABLE IF NOT EXISTS favorites (
	token_id     INTEGER NOT NULL,
	channel_uuid TEXT NOT NULL,
	position     INTEGER NOT NULL DEFAULT 0,
	PRIMARY KEY (token_id, channel_uuid),
	FOREIGN KEY (token_id) REFERENCES tokens(id) ON DELETE CASCADE
);
CREATE TABLE IF NOT EXISTS settings (
	key   TEXT PRIMARY KEY,
	value TEXT NOT NULL
);
`)
	return err
}

// ---------------------------------------------------------------- channels

// UpsertChannels refreshes channels from upstream while preserving the
// admin-managed fields (enabled, custom_name). Channels that vanished
// upstream are removed.
func (s *Store) UpsertChannels(channels []model.Channel) error {
	ctx := context.Background()
	tx, err := s.db.BeginTx(ctx, nil)
	if err != nil {
		return err
	}
	defer func() { _ = tx.Rollback() }()

	now := time.Now().Unix()
	for _, ch := range channels {
		resJSON, err := json.Marshal(ch.Resolutions)
		if err != nil {
			return err
		}
		_, err = tx.ExecContext(ctx, `
INSERT INTO channels (uuid, name, num, category, multicast_host, resolutions, timeshift_alias, is_show_back, sort_num, enabled, updated_at)
VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 1, ?)
ON CONFLICT(uuid) DO UPDATE SET
	name = excluded.name,
	num = excluded.num,
	category = excluded.category,
	multicast_host = excluded.multicast_host,
	resolutions = excluded.resolutions,
	timeshift_alias = excluded.timeshift_alias,
	is_show_back = excluded.is_show_back,
	sort_num = excluded.sort_num,
	updated_at = excluded.updated_at`,
			ch.UUID, ch.Name, ch.Num, ch.Category, ch.MulticastHost, string(resJSON),
			ch.TimeShiftAlias, ch.IsShowBack, ch.SortNum, now)
		if err != nil {
			return fmt.Errorf("upsert channel %s: %w", ch.UUID, err)
		}
	}

	// Remove channels that no longer exist upstream.
	if len(channels) > 0 {
		args := make([]any, 0, len(channels)+1)
		query := "DELETE FROM channels WHERE uuid NOT IN ("
		for i, ch := range channels {
			if i > 0 {
				query += ","
			}
			query += "?"
			args = append(args, ch.UUID)
		}
		query += ")"
		if _, err := tx.ExecContext(ctx, query, args...); err != nil {
			return fmt.Errorf("prune channels: %w", err)
		}
	}

	return tx.Commit()
}

// LoadChannels returns all channels ordered by category and sort number.
func (s *Store) LoadChannels() ([]model.Channel, error) {
	rows, err := s.db.Query(`SELECT uuid, name, custom_name, num, category, multicast_host, resolutions, timeshift_alias, is_show_back, sort_num, enabled FROM channels`)
	if err != nil {
		return nil, err
	}
	defer rows.Close()

	var channels []model.Channel
	for rows.Next() {
		var ch model.Channel
		var resJSON string
		var customName string
		var enabled int
		var isShowBack int
		if err := rows.Scan(&ch.UUID, &ch.Name, &customName, &ch.Num, &ch.Category, &ch.MulticastHost, &resJSON, &ch.TimeShiftAlias, &isShowBack, &ch.SortNum, &enabled); err != nil {
			return nil, err
		}
		ch.CustomName = customName
		ch.IsShowBack = isShowBack == 1
		ch.Enabled = enabled == 1
		if err := json.Unmarshal([]byte(resJSON), &ch.Resolutions); err != nil {
			return nil, fmt.Errorf("decode resolutions of %s: %w", ch.UUID, err)
		}
		channels = append(channels, ch)
	}
	return channels, rows.Err()
}

// UpdateChannelOverride updates admin-managed channel fields.
func (s *Store) UpdateChannelOverride(uuid string, enabled *bool, customName *string) error {
	if enabled != nil {
		v := 0
		if *enabled {
			v = 1
		}
		if _, err := s.db.Exec(`UPDATE channels SET enabled = ? WHERE uuid = ?`, v, uuid); err != nil {
			return err
		}
	}
	if customName != nil {
		if _, err := s.db.Exec(`UPDATE channels SET custom_name = ? WHERE uuid = ?`, *customName, uuid); err != nil {
			return err
		}
	}
	return nil
}

// CountChannels returns the number of channels (all, including disabled).
func (s *Store) CountChannels() (int, error) {
	var n int
	if err := s.db.QueryRow(`SELECT COUNT(*) FROM channels`).Scan(&n); err != nil {
		return 0, err
	}
	return n, nil
}

// ---------------------------------------------------------------- epg

// UpsertEPG replaces the programs of one channel/day and stamps the refresh
// time used by the stale-while-revalidate EPG logic.
func (s *Store) UpsertEPG(uuid, date string, programs []model.Program) error {
	b, err := json.Marshal(programs)
	if err != nil {
		return err
	}
	now := time.Now().Unix()
	_, err = s.db.Exec(`
INSERT INTO epg (channel_uuid, date, programs) VALUES (?, ?, ?)
ON CONFLICT(channel_uuid, date) DO UPDATE SET programs = excluded.programs`,
		uuid, date, string(b))
	if err != nil {
		return err
	}
	_, err = s.db.Exec(`
INSERT INTO epg_refresh (channel_uuid, date, updated_at) VALUES (?, ?, ?)
ON CONFLICT(channel_uuid, date) DO UPDATE SET updated_at = excluded.updated_at`,
		uuid, date, now)
	return err
}

// EPGUpdatedAt reports when a channel/day was last fetched. ok=false when the
// day has never been synced.
func (s *Store) EPGUpdatedAt(uuid, date string) (t time.Time, ok bool) {
	var ts int64
	err := s.db.QueryRow(`SELECT updated_at FROM epg_refresh WHERE channel_uuid = ? AND date = ?`, uuid, date).Scan(&ts)
	if err != nil {
		return time.Time{}, false
	}
	return time.Unix(ts, 0), true
}

// LoadEPG returns the programs of one channel/day.
func (s *Store) LoadEPG(uuid, date string) ([]model.Program, error) {
	var blob string
	err := s.db.QueryRow(`SELECT programs FROM epg WHERE channel_uuid = ? AND date = ?`, uuid, date).Scan(&blob)
	if errors.Is(err, sql.ErrNoRows) {
		return nil, nil
	}
	if err != nil {
		return nil, err
	}
	var programs []model.Program
	if err := json.Unmarshal([]byte(blob), &programs); err != nil {
		return nil, err
	}
	return programs, nil
}

// EPGCoverage returns channel counts per date (YYYY-MM-DD).
func (s *Store) EPGCoverage() (map[string]int, error) {
	rows, err := s.db.Query(`SELECT date, COUNT(*) FROM epg GROUP BY date ORDER BY date`)
	if err != nil {
		return nil, err
	}
	defer rows.Close()

	out := map[string]int{}
	for rows.Next() {
		var d string
		var n int
		if err := rows.Scan(&d, &n); err != nil {
			return nil, err
		}
		out[d] = n
	}
	return out, rows.Err()
}

// DeleteEPGBefore removes stale EPG days.
func (s *Store) DeleteEPGBefore(date string) error {
	_, err := s.db.Exec(`DELETE FROM epg WHERE date < ?`, date)
	return err
}

// ---------------------------------------------------------------- tokens

// CreatePairing binds a 6-digit one-time code to a token plaintext with a TTL.
func (s *Store) CreatePairing(plaintext, name string, ttl time.Duration) (string, error) {
	if _, err := s.db.Exec(`DELETE FROM pairings WHERE expires_at < ?`, time.Now().Unix()); err != nil {
		return "", err
	}
	for i := 0; i < 5; i++ {
		n, err := rand.Int(rand.Reader, big.NewInt(900000))
		if err != nil {
			return "", err
		}
		code := fmt.Sprintf("%d", 100000+n.Int64())
		_, err = s.db.Exec(
			`INSERT INTO pairings (code, plaintext, name, expires_at) VALUES (?, ?, ?, ?)`,
			code, plaintext, name, time.Now().Add(ttl).Unix(),
		)
		if err == nil {
			return code, nil
		}
		if !errors.Is(err, sql.ErrNoRows) && !isUniqueViolation(err) {
			return "", err
		}
	}
	return "", errors.New("pairing code collision")
}

// RedeemPairing consumes a code and returns the bound plaintext. ok=false
// means the code is unknown, expired or already used.
func (s *Store) RedeemPairing(code string) (plaintext, name string, ok bool, err error) {
	err = s.db.QueryRow(
		`SELECT plaintext, name FROM pairings WHERE code = ? AND expires_at >= ?`,
		code, time.Now().Unix(),
	).Scan(&plaintext, &name)
	if errors.Is(err, sql.ErrNoRows) {
		return "", "", false, nil
	}
	if err != nil {
		return "", "", false, err
	}
	if _, err := s.db.Exec(`DELETE FROM pairings WHERE code = ?`, code); err != nil {
		return "", "", false, err
	}
	return plaintext, name, true, nil
}

func isUniqueViolation(err error) bool {
	return err != nil && strings.Contains(err.Error(), "UNIQUE")
}

// CreateToken issues a new device token and returns its plaintext once.
func (s *Store) CreateToken(name string) (string, model.Token, error) {
	raw := make([]byte, 16)
	if _, err := rand.Read(raw); err != nil {
		return "", model.Token{}, err
	}
	plaintext := "iptv-" + hex.EncodeToString(raw)
	hash := HashToken(plaintext)

	tok := model.Token{
		Name:      name,
		Hash:      hash,
		CreatedAt: time.Now(),
	}
	res, err := s.db.Exec(`INSERT INTO tokens (name, hash, created_at) VALUES (?, ?, ?)`, name, hash, tok.CreatedAt.Unix())
	if err != nil {
		return "", model.Token{}, err
	}
	tok.ID, _ = res.LastInsertId()
	return plaintext, tok, nil
}

// HashToken computes the stored form of a token.
func HashToken(plaintext string) string {
	sum := sha256.Sum256([]byte(plaintext))
	return hex.EncodeToString(sum[:])
}

// ListTokens returns all tokens.
func (s *Store) ListTokens() ([]model.Token, error) {
	rows, err := s.db.Query(`SELECT id, name, hash, created_at, last_used_at, revoked FROM tokens ORDER BY id`)
	if err != nil {
		return nil, err
	}
	defer rows.Close()

	var tokens []model.Token
	for rows.Next() {
		var t model.Token
		var createdAt int64
		var lastUsed sql.NullInt64
		var revoked int
		if err := rows.Scan(&t.ID, &t.Name, &t.Hash, &createdAt, &lastUsed, &revoked); err != nil {
			return nil, err
		}
		t.CreatedAt = time.Unix(createdAt, 0)
		if lastUsed.Valid {
			lu := time.Unix(lastUsed.Int64, 0)
			t.LastUsed = &lu
		}
		t.Revoked = revoked == 1
		tokens = append(tokens, t)
	}
	return tokens, rows.Err()
}

// RevokeToken marks a token unusable without deleting usage history.
func (s *Store) RevokeToken(id int64, revoked bool) error {
	v := 0
	if revoked {
		v = 1
	}
	res, err := s.db.Exec(`UPDATE tokens SET revoked = ? WHERE id = ?`, v, id)
	if err != nil {
		return err
	}
	if n, _ := res.RowsAffected(); n == 0 {
		return fmt.Errorf("token %d not found", id)
	}
	return nil
}

// DeleteToken removes a token and its favorites.
func (s *Store) DeleteToken(id int64) error {
	res, err := s.db.Exec(`DELETE FROM tokens WHERE id = ?`, id)
	if err != nil {
		return err
	}
	if n, _ := res.RowsAffected(); n == 0 {
		return fmt.Errorf("token %d not found", id)
	}
	return nil
}

// FindTokenByPlaintext resolves a token by its plaintext and checks validity.
func (s *Store) FindTokenByPlaintext(plaintext string) (*model.Token, error) {
	var t model.Token
	var createdAt int64
	var lastUsed sql.NullInt64
	var revoked int
	err := s.db.QueryRow(`SELECT id, name, hash, created_at, last_used_at, revoked FROM tokens WHERE hash = ?`, HashToken(plaintext)).
		Scan(&t.ID, &t.Name, &t.Hash, &createdAt, &lastUsed, &revoked)
	if errors.Is(err, sql.ErrNoRows) {
		return nil, nil
	}
	if err != nil {
		return nil, err
	}
	t.CreatedAt = time.Unix(createdAt, 0)
	if lastUsed.Valid {
		lu := time.Unix(lastUsed.Int64, 0)
		t.LastUsed = &lu
	}
	t.Revoked = revoked == 1
	return &t, nil
}

// TouchToken updates the last-used timestamp.
func (s *Store) TouchToken(id int64) error {
	_, err := s.db.Exec(`UPDATE tokens SET last_used_at = ? WHERE id = ?`, time.Now().Unix(), id)
	return err
}

// ---------------------------------------------------------------- favorites

// ListFavorites returns the favorite channel uuids of a token, in order.
func (s *Store) ListFavorites(tokenID int64) ([]string, error) {
	rows, err := s.db.Query(`SELECT channel_uuid FROM favorites WHERE token_id = ? ORDER BY position`, tokenID)
	if err != nil {
		return nil, err
	}
	defer rows.Close()

	var uuids []string
	for rows.Next() {
		var u string
		if err := rows.Scan(&u); err != nil {
			return nil, err
		}
		uuids = append(uuids, u)
	}
	return uuids, rows.Err()
}

// SetFavorites replaces the favorite set of a token.
func (s *Store) SetFavorites(tokenID int64, uuids []string) error {
	tx, err := s.db.Begin()
	if err != nil {
		return err
	}
	defer func() { _ = tx.Rollback() }()

	if _, err := tx.Exec(`DELETE FROM favorites WHERE token_id = ?`, tokenID); err != nil {
		return err
	}
	for i, u := range uuids {
		if _, err := tx.Exec(`INSERT INTO favorites (token_id, channel_uuid, position) VALUES (?, ?, ?)`, tokenID, u, i); err != nil {
			return err
		}
	}
	return tx.Commit()
}

// ---------------------------------------------------------------- settings

// GetSetting returns a persisted setting.
func (s *Store) GetSetting(key string) (string, bool, error) {
	var v string
	err := s.db.QueryRow(`SELECT value FROM settings WHERE key = ?`, key).Scan(&v)
	if errors.Is(err, sql.ErrNoRows) {
		return "", false, nil
	}
	if err != nil {
		return "", false, err
	}
	return v, true, nil
}

// SetSetting persists a setting.
func (s *Store) SetSetting(key, value string) error {
	_, err := s.db.Exec(`
INSERT INTO settings (key, value) VALUES (?, ?)
ON CONFLICT(key) DO UPDATE SET value = excluded.value`, key, value)
	return err
}
