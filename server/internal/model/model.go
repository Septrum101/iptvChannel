// Package model defines the domain models shared across the server.
package model

import (
	"time"
)

// Channel categories, mapped from the upstream chlist actionType.
const (
	CategoryCCTV  = "央视"
	CategorySat   = "卫视"
	CategoryLocal = "本地"
	CategoryUHD   = "超高清"
	CategoryOther = "其他"
)

// Categories returns the display order of all categories.
var Categories = []string{CategoryCCTV, CategorySat, CategoryLocal, CategoryUHD, CategoryOther}

// Channel is a TV channel aggregated from the upstream source.
type Channel struct {
	UUID           string       `json:"uuid"`
	Name           string       `json:"name"`
	CustomName     string       `json:"customName,omitempty"`
	Num            string       `json:"num"`
	Category       string       `json:"category"`
	MulticastHost  string       `json:"multicastHost"`
	Resolutions    []Resolution `json:"resolutions"`
	TimeShiftAlias string       `json:"timeShiftAlias,omitempty"`
	IsShowBack     bool         `json:"isShowBack"`
	SortNum        int          `json:"sortNum"`
	Enabled        bool         `json:"enabled"`
}

// DisplayName returns the admin-customized name, or the original one.
func (c *Channel) DisplayName() string {
	if c.CustomName != "" {
		return c.CustomName
	}
	return c.Name
}

// Resolution is a single quality variant of a channel.
type Resolution struct {
	Name          string `json:"name"`
	URL           string `json:"url"` // rtp://host:port with capability params
	MulticastHost string `json:"multicastHost"`
}

// Program is one EPG entry, optionally carrying a catchup HLS URL.
type Program struct {
	ChannelUUID string `json:"channelUuid"`
	Date        string `json:"date"` // YYYY-MM-DD
	Name        string `json:"name"`
	Start       int64  `json:"start"` // unix seconds
	End         int64  `json:"end"`   // unix seconds
	CatchupURL  string `json:"catchupUrl,omitempty"`
}

// Token is a device credential used by client apps.
type Token struct {
	ID        int64      `json:"id"`
	Name      string     `json:"name"`
	Hash      string     `json:"-"`
	CreatedAt time.Time  `json:"createdAt"`
	LastUsed  *time.Time `json:"lastUsed"`
	Revoked   bool       `json:"revoked"`
}

// Setting names persisted in the settings table.
const (
	SettingJwtSecret = "jwt_secret"
)
