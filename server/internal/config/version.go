package config

import "fmt"

const appName = "iptvChannel"

var (
	version = "dev"
	date    = "unknown"
)

// GetVersion returns the full version banner.
func GetVersion() string {
	return fmt.Sprintf("%s %s, built at %s", appName, version, date)
}

// Version returns the raw build version injected via ldflags.
func Version() string {
	return version
}

// BuildDate returns the raw build date injected via ldflags.
func BuildDate() string {
	return date
}

// AppName returns the application name.
func AppName() string {
	return appName
}
