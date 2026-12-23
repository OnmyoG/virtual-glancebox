package main

import (
	"context"
	"errors"
	"flag"
	"fmt"
	"os"
	"os/signal"
	"time"
)

type options struct {
	headless, private bool
	pairFile, cli, ip string
	port              int
}

func main() {
	var cfg options
	var profile string
	flag.StringVar(&profile, "profile", "", "add or remove the phone theme profile in Glance, then exit")
	flag.BoolVar(&cfg.headless, "headless", false, "loopback-only test process with temporary keys")
	flag.StringVar(&cfg.pairFile, "pair-file", "", "new private file for a headless test pairing string")
	flag.StringVar(&cfg.cli, "glance", "", "absolute path to the installed glance.exe CLI")
	flag.StringVar(&cfg.ip, "bind", "", "local adapter IPv4 address, or 127.0.0.1 for testing")
	flag.IntVar(&cfg.port, "port", 58768, "TCP port for the phone, or 0 to choose a free port")
	flag.BoolVar(&cfg.private, "private", false, "hide titles, projects and details")
	flag.Parse()
	if profile != "" {
		if profile != "add" && profile != "remove" {
			os.Exit(2)
		}
		path, err := identityFile()
		if err == nil {
			err = changePhoneProfile(path, profile == "add")
		}
		if err != nil {
			fmt.Fprintln(os.Stderr, err)
			os.Exit(1)
		}
		return
	}
	if cfg.port < 0 || cfg.port > 65535 || flag.NArg() != 0 {
		fmt.Fprintln(os.Stderr, "invalid port or arguments")
		os.Exit(2)
	}
	if cfg.headless {
		if err := testLink(cfg); err != nil {
			fmt.Fprintln(os.Stderr, err)
			os.Exit(1)
		}
		return
	}
	if cfg.pairFile != "" {
		fmt.Fprintln(os.Stderr, "--pair-file requires --headless")
		os.Exit(2)
	}
	runWindow(cfg)
}

// Test mode cannot expose real desktop state to the network. The file is
// create-only, contains a disposable credential, and doubles as a stop signal.
func testLink(cfg options) error {
	if cfg.ip != "" && cfg.ip != "127.0.0.1" {
		return errors.New("headless mode requires loopback")
	}
	if cfg.pairFile == "" {
		return errors.New("choose a new --pair-file for this test")
	}
	id, err := newIdentity()
	if err != nil {
		return err
	}
	ctx, cancel := signal.NotifyContext(context.Background(), os.Interrupt)
	defer cancel()
	m := &monitor{salt: id.IDSalt, privacy: cfg.private}
	l, err := openLink("127.0.0.1", cfg.port, id, m)
	if err != nil {
		return err
	}
	defer l.close()
	go m.run(ctx, cfg.cli)
	out, err := os.OpenFile(cfg.pairFile, os.O_CREATE|os.O_EXCL|os.O_WRONLY, 0600)
	if err != nil {
		return err
	}
	info, err := out.Stat()
	if err == nil {
		_, err = out.WriteString(id.pairing(l.address))
	}
	closeErr := out.Close()
	if err != nil {
		return err
	}
	if closeErr != nil {
		return closeErr
	}
	fmt.Println("Agent Screen test listening on " + l.address)
	timer := time.NewTicker(time.Second)
	defer timer.Stop()
	for {
		select {
		case <-ctx.Done():
			current, e := os.Stat(cfg.pairFile)
			if e == nil && os.SameFile(current, info) {
				_ = os.Remove(cfg.pairFile)
			}
			return nil
		case <-timer.C:
			current, e := os.Stat(cfg.pairFile)
			if e != nil || !os.SameFile(current, info) || l.failed.Load() {
				return nil
			}
		}
	}
}
