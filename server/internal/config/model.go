package config

import "time"

// Config is the root configuration schema.
type Config struct {
	LogLevel      string `yaml:"LogLevel"`
	Cron          string `yaml:"Cron"`
	MaxConcurrent int    `yaml:"MaxConcurrent"`
	Address       string `yaml:"Address"`
	DataDir       string `yaml:"DataDir"`

	Source Source `yaml:"Source"`
	Proxy  Proxy  `yaml:"Proxy"`
	Auth   Auth   `yaml:"Auth"`
}

// Source describes the upstream channel/EPG provider.
type Source struct {
	Provider      string `yaml:"Provider"`
	ApiHost       string `yaml:"ApiHost"`
	AbilityString string `yaml:"AbilityString"`
	SnapshotPath  string `yaml:"SnapshotPath"`
	EpgDaysBack   int    `yaml:"EpgDaysBack"`
	EpgDaysAhead  int    `yaml:"EpgDaysAhead"`
}

// Proxy controls the built-in video proxy (udpxy + HLS).
type Proxy struct {
	Enabled            bool          `yaml:"Enabled"`
	ExternalAddr       string        `yaml:"ExternalAddr"`
	MulticastInterface string        `yaml:"MulticastInterface"`
	HlsCacheEnabled    bool          `yaml:"HlsCacheEnabled"`
	HlsCacheDir        string        `yaml:"HlsCacheDir"`
	HlsCacheTTL        time.Duration `yaml:"HlsCacheTTL"`
}

// Auth holds admin credentials for the management console.
type Auth struct {
	AdminUser string `yaml:"AdminUser"`
	AdminPass string `yaml:"AdminPass"`
	JwtSecret string `yaml:"JwtSecret"`
}
