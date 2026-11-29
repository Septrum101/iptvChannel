package proxy

import (
	"context"
	"fmt"
	"io"
	"net"
	"net/http"
	"net/http/httptest"
	"sync/atomic"
	"testing"
	"time"
)

// startSource pumps 1316-byte TS-like packets into a multicast group on the
// default interface (~10 Mbps at 1ms intervals). IP_MULTICAST_LOOP is on by
// default, so a local listener on the same host receives them.
func startSource(t *testing.T, group string, interval time.Duration) (stop func(), sent *atomic.Int64) {
	t.Helper()
	conn, err := net.ListenUDP("udp4", &net.UDPAddr{IP: net.IPv4zero, Port: 0})
	if err != nil {
		t.Skipf("udp socket: %v", err)
	}
	dst, err := net.ResolveUDPAddr("udp4", group)
	if err != nil {
		t.Fatalf("resolve: %v", err)
	}
	var total atomic.Int64
	done := make(chan struct{})
	go func() {
		pkt := make([]byte, 1316)
		for i := range pkt {
			pkt[i] = byte(i)
		}
		for {
			select {
			case <-done:
				return
			default:
			}
			if _, err := conn.WriteToUDP(pkt, dst); err == nil {
				total.Add(1)
			}
			time.Sleep(interval)
		}
	}()
	return func() { close(done); conn.Close() }, &total
}

// TestLiveChannelSwitchStorm is an end-to-end reproduction of the reported
// "second client switching channels kills the first client's stream":
// an observer pulls group A continuously while a churn client rapidly
// joins/leaves groups A and B. The observer must never see its stream cut.
func TestLiveChannelSwitchStorm(t *testing.T) {
	grpA, grpB := "239.255.0.11:5199", "239.255.0.12:5199"
	stopA, sentA := startSource(t, grpA, time.Millisecond)
	defer stopA()
	stopB, _ := startSource(t, grpB, time.Millisecond)
	defer stopB()

	u, err := NewUdpxy(NewManager(), "")
	if err != nil {
		t.Fatalf("NewUdpxy: %v", err)
	}

	mux := http.NewServeMux()
	mux.HandleFunc("/rtp/", func(w http.ResponseWriter, r *http.Request) {
		host := r.URL.Path[len("/rtp/"):]
		u.Serve(w, r, host, "test", 1)
	})
	srv := httptest.NewServer(mux)
	defer srv.Close()

	var obsBytes atomic.Int64
	obsDone := make(chan error, 1)
	ctx, cancelObserver := context.WithCancel(context.Background())
	defer cancelObserver() // unblocks the observer during cleanup so httptest.Server.Close does not hang
	go func() {
		req, _ := http.NewRequestWithContext(ctx, http.MethodGet, srv.URL+"/rtp/"+grpA, nil)
		resp, err := http.DefaultClient.Do(req)
		if err != nil {
			obsDone <- fmt.Errorf("observer connect: %w", err)
			return
		}
		defer resp.Body.Close()
		buf := make([]byte, 32*1024)
		for {
			n, err := resp.Body.Read(buf)
			if n > 0 {
				obsBytes.Add(int64(n))
			}
			if err != nil {
				if ctx.Err() != nil {
					return // the test was cancelled on purpose
				}
				obsDone <- fmt.Errorf("observer stream cut after %d bytes: %w", obsBytes.Load(), err)
				return
			}
		}
	}()

	time.Sleep(700 * time.Millisecond)
	base := obsBytes.Load()
	if base == 0 {
		t.Fatal("observer received nothing before storm — multicast loop not working?")
	}

	const rounds = 200
	for i := 0; i < rounds; i++ {
		target := grpB
		if i%3 == 0 {
			target = grpA
		}
		resp, err := http.Get(srv.URL + "/rtp/" + target)
		if err != nil {
			continue
		}
		io.CopyN(io.Discard, resp.Body, 64*1024)
		resp.Body.Close()
	}

	select {
	case err := <-obsDone:
		t.Fatalf("observer died during storm: %v", err)
	case <-time.After(300 * time.Millisecond):
	}

	got := obsBytes.Load() - base
	if got < 1316*50 {
		t.Fatalf("observer received too little during storm: %d bytes (source sent %d)", got, sentA.Load())
	}
	t.Logf("observer survived storm: %d bytes during storm, source sent %d packets", got, sentA.Load())
}

// TestTokenKickCutsStream verifies the channel-switch bandwidth fix: when the
// same device token starts a new stream, CloseByToken must immediately cut
// the old session's stream even though its TCP connection is still "alive"
// (simulating a tunnel swallowing the RST — the client is gone but the
// connection lingers).
func TestTokenKickCutsStream(t *testing.T) {
	grpA := "239.255.0.13:5199"
	stopA, _ := startSource(t, grpA, time.Millisecond)
	defer stopA()

	mgr := NewManager()
	u, err := NewUdpxy(mgr, "")
	if err != nil {
		t.Fatalf("NewUdpxy: %v", err)
	}

	mux := http.NewServeMux()
	mux.HandleFunc("/rtp/", func(w http.ResponseWriter, r *http.Request) {
		host := r.URL.Path[len("/rtp/"):]
		u.Serve(w, r, host, "test", 42) // tokenID 42
	})
	srv := httptest.NewServer(mux)
	defer srv.Close()

	// Old stream: client vanished but connection lingers (we simply never read).
	ctx, cancel := context.WithCancel(context.Background())
	defer cancel()
	req, _ := http.NewRequestWithContext(ctx, http.MethodGet, srv.URL+"/rtp/"+grpA, nil)
	resp, err := http.DefaultClient.Do(req)
	if err != nil {
		t.Fatalf("connect: %v", err)
	}
	defer resp.Body.Close()

	// Wait until the session is registered and streaming.
	deadline := time.Now().Add(3 * time.Second)
	for time.Now().Before(deadline) {
		if mgr.Count() > 0 {
			break
		}
		time.Sleep(20 * time.Millisecond)
	}
	if mgr.Count() == 0 {
		t.Fatal("no live session registered")
	}

	// Channel switch: v2ChannelPlay equivalent kicks the token's live session.
	if n := mgr.CloseByToken(42, KindLive); n != 1 {
		t.Fatalf("CloseByToken kicked %d sessions, want 1", n)
	}

	// The lingering connection must be cut by the server now: body read ends.
	errCh := make(chan error, 1)
	go func() {
		buf := make([]byte, 4096)
		// first read may already be EOF
		if _, err := resp.Body.Read(buf); err != nil {
			errCh <- err
		} else {
			// keep reading until the cut propagates
			for {
				if _, err := resp.Body.Read(buf); err != nil {
					errCh <- err
					return
				}
			}
		}
	}()
	select {
	case <-errCh:
		// stream cut as expected
	case <-time.After(3 * time.Second):
		t.Fatal("old stream still alive 3s after token kick")
	}
	if mgr.Count() != 0 {
		t.Fatalf("sessions after kick: %d, want 0", mgr.Count())
	}
}
