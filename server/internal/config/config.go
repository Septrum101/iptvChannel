package config

import (
	"errors"
	"fmt"
	"path/filepath"
	"strings"
	"sync"

	log "github.com/sirupsen/logrus"
	"github.com/spf13/viper"
)

var (
	confOnce sync.Once
	conf     = new(Config)
)

// ReadConfig loads the configuration once from yaml files, environment
// variables (prefix IPTV_, dots replaced by underscores, e.g.
// IPTV_SOURCE_APIHOST) and built-in defaults.
func ReadConfig() *Config {
	confOnce.Do(func() {
		v := viper.New()
		v.SetConfigName("config")
		v.SetConfigType("yaml")
		v.AddConfigPath("/etc/" + appName)
		v.AddConfigPath("$HOME/." + appName)
		v.AddConfigPath(".")

		setDefaults(v)

		v.SetEnvPrefix("IPTV")
		v.SetEnvKeyReplacer(strings.NewReplacer(".", "_"))
		v.AutomaticEnv()

		if err := v.ReadInConfig(); err != nil {
			var nf viper.ConfigFileNotFoundError
			if !errors.As(err, &nf) {
				log.Panicf("fatal error config file: %v", err)
			}
			log.Warn("config file not found, falling back to defaults and environment variables")
		}

		if err := v.Unmarshal(conf); err != nil {
			log.Panic(err)
		}

		normalize(conf)
	})

	return conf
}

func setDefaults(v *viper.Viper) {
	v.SetDefault("LogLevel", "info")
	v.SetDefault("Cron", "5 */12 * * *")
	v.SetDefault("MaxConcurrent", 5)
	v.SetDefault("Address", "0.0.0.0:8888")
	v.SetDefault("DataDir", "data")

	v.SetDefault("Source.Provider", "ysten")
	v.SetDefault("Source.ApiHost", "http://183.223.113.218:7070/ysten-wtv-epg/epg/wtv/")
	v.SetDefault("Source.AbilityString", `{"userGroupIds":["3174"]}`)
	v.SetDefault("Source.EpgDaysBack", 7)
	v.SetDefault("Source.EpgDaysAhead", 2)

	v.SetDefault("Proxy.Enabled", true)
	v.SetDefault("Proxy.ExternalAddr", "")
	v.SetDefault("Proxy.HlsCacheEnabled", false)
	v.SetDefault("Proxy.HlsCacheTTL", "2h")

	v.SetDefault("Auth.AdminUser", "admin")
	v.SetDefault("Auth.AdminPass", "")
}

func normalize(c *Config) {
	c.Source.Provider = strings.ToLower(c.Source.Provider)
	c.Source.ApiHost = strings.TrimRight(c.Source.ApiHost, "/") + "/"

	if c.Source.SnapshotPath == "" {
		c.Source.SnapshotPath = filepath.Join(c.DataDir, "chlist_snapshot.json")
	} else if !filepath.IsAbs(c.Source.SnapshotPath) {
		c.Source.SnapshotPath = filepath.Join(c.DataDir, filepath.Base(c.Source.SnapshotPath))
	}
	if c.Proxy.HlsCacheDir == "" {
		c.Proxy.HlsCacheDir = filepath.Join(c.DataDir, "hls_cache")
	}

	if c.MaxConcurrent <= 0 {
		c.MaxConcurrent = 5
	}
	if c.MaxConcurrent > 16 {
		c.MaxConcurrent = 16
	}
	if c.Source.EpgDaysBack < 0 || c.Source.EpgDaysBack > 7 {
		c.Source.EpgDaysBack = 7
	}
	if c.Source.EpgDaysAhead < 0 || c.Source.EpgDaysAhead > 7 {
		c.Source.EpgDaysAhead = 2
	}
	if c.Proxy.HlsCacheTTL <= 0 {
		c.Proxy.HlsCacheTTL = 0
	}

	if c.Proxy.Enabled && c.Proxy.ExternalAddr == "" {
		log.Warn("Proxy.ExternalAddr is empty, play URLs will be built from the request host")
	}
	if c.Source.ApiHost == "/" {
		log.Warn("Source.ApiHost is empty, only the snapshot fallback can be used")
	}

	// A missing admin password gets a random one, printed once at startup.
	if c.Auth.AdminPass == "" {
		c.Auth.AdminPass = randomPassword(12)
		log.Warnf("Auth.AdminPass not set, generated a random password for user %q: %s",
			c.Auth.AdminUser, c.Auth.AdminPass)
	}
}

// Validate reports configuration problems that should block startup.
func (c *Config) Validate() error {
	switch c.Source.Provider {
	case "ysten":
	default:
		return fmt.Errorf("unsupported source provider: %s", c.Source.Provider)
	}
	if c.Source.ApiHost == "" || c.Source.ApiHost == "/" {
		return errors.New("Source.ApiHost is required")
	}
	if _, err := parseCron(c.Cron); err != nil {
		return fmt.Errorf("invalid Cron expression: %w", err)
	}
	return nil
}

// parseCron is isolated so the cron parser dependency stays in one place.
func parseCron(spec string) (any, error) {
	p := cronParser()
	return p.Parse(spec)
}
