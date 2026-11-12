package config

import (
	"crypto/rand"
	"encoding/hex"

	"github.com/robfig/cron/v3"
)

func cronParser() cron.Parser {
	return cron.NewParser(cron.Minute | cron.Hour | cron.Dom | cron.Month | cron.Dow)
}

// randomPassword returns a cryptographically random hex string of n bytes.
func randomPassword(n int) string {
	b := make([]byte, n)
	if _, err := rand.Read(b); err != nil {
		panic(err)
	}
	return hex.EncodeToString(b)[:n]
}
