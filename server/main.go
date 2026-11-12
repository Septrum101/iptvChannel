package main

import (
	"context"
	"errors"
	"net/http"
	"os"
	"os/signal"
	"path/filepath"
	"syscall"
	"time"

	"github.com/robfig/cron/v3"
	log "github.com/sirupsen/logrus"

	"github.com/Septrum101/iptvChannel/internal/config"
	"github.com/Septrum101/iptvChannel/internal/server"
	"github.com/Septrum101/iptvChannel/internal/store"
	syncpkg "github.com/Septrum101/iptvChannel/internal/sync"
	"github.com/Septrum101/iptvChannel/internal/ysten"
)

func main() {
	cfg := config.ReadConfig()

	level, err := log.ParseLevel(cfg.LogLevel)
	if err != nil {
		log.Panic(err)
	}
	log.SetLevel(level)
	if level == log.DebugLevel || level == log.TraceLevel {
		log.SetReportCaller(true)
	}

	if err := cfg.Validate(); err != nil {
		log.Panic(err)
	}

	// storage
	st, err := store.Open(filepath.Join(cfg.DataDir, "iptv.db"))
	if err != nil {
		log.Panic(err)
	}
	defer func() { _ = st.Close() }()

	// hot settings: DB values override the config file
	hot := config.NewHot(cfg.Source.AbilityString, cfg.Proxy.ExternalAddr)
	if v, ok, err := st.GetSetting("hot.abilityString"); err == nil && ok && v != "" {
		hot.SetAbilityString(v)
	} else if err != nil {
		log.WithError(err).Warn("load abilityString override failed")
	}
	if v, ok, err := st.GetSetting("hot.externalAddr"); err == nil && ok {
		hot.SetExternalAddr(v)
	} else if err != nil {
		log.WithError(err).Warn("load externalAddr override failed")
	}

	// upstream + sync
	src := ysten.New(cfg.Source.ApiHost, hot.AbilityString, cfg.Source.SnapshotPath)
	syncer := syncpkg.New(cfg, src, st)

	srv, err := server.New(server.Deps{Cfg: cfg, Hot: hot, Store: st, Syncer: syncer})
	if err != nil {
		log.Panic(err)
	}

	// initial sync in the background, then on schedule
	syncer.RunAsync()
	c := cron.New()
	if _, err := c.AddJob(cfg.Cron, cron.NewChain(cron.SkipIfStillRunning(cron.DefaultLogger)).Then(syncer)); err != nil {
		log.Panic(err)
	}
	c.Start()

	log.Infof("%s listening on %s", config.GetVersion(), cfg.Address)
	go func() {
		if err := srv.Start(); !errors.Is(err, http.ErrServerClosed) {
			log.Panic(err)
		}
	}()

	// graceful shutdown
	quit := make(chan os.Signal, 1)
	signal.Notify(quit, os.Interrupt, syscall.SIGTERM)
	<-quit

	log.Info("shutting down..")
	ctx, cancel := context.WithTimeout(context.Background(), 10*time.Second)
	defer cancel()

	c.Stop() // waits for running jobs
	if err := srv.Shutdown(ctx); err != nil {
		log.Panic(err)
	}
	log.Info("bye")
}
