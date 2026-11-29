package proxy

import (
	"fmt"
	"net"

	"golang.org/x/net/ipv4"
	"net/http"
	"sync"
	"sync/atomic"
	"syscall"
	"time"

	log "github.com/sirupsen/logrus"
)

// Udpxy is a built-in udpxy replacement: it joins RTP multicast groups on the
// IPTV network and re-serves the MPEG-TS payload over HTTP chunked responses.
type Udpxy struct {
	mgr   *Manager
	iface *net.Interface // nil: default multicast interface

	mu     sync.Mutex
	groups map[string]*mcastGroup
}

// mcastGroup is one joined multicast address with fan-out to subscribers.
type mcastGroup struct {
	owner   *Udpxy
	host    string
	groupIP net.IP // this group's multicast address (readLoop filters by it to keep foreign streams out)
	conn    *net.UDPConn

	rxPkts  atomic.Int64 // packets received (a probe point for diagnosing an upstream outage)
	rxBytes atomic.Int64

	mu     sync.Mutex
	subs   map[chan []byte]struct{}
	closed bool
}

// NewUdpxy creates the live proxy.
func NewUdpxy(mgr *Manager, multicastIface string) (*Udpxy, error) {
	u := &Udpxy{mgr: mgr, groups: make(map[string]*mcastGroup)}
	if multicastIface != "" {
		iface, err := net.InterfaceByName(multicastIface)
		if err != nil {
			return nil, fmt.Errorf("multicast interface %q: %w", multicastIface, err)
		}
		u.iface = iface
	}
	return u, nil
}

// ParseTarget validates "239.11.0.65:5140" style targets and rejects
// non-multicast addresses so the proxy cannot be abused as a generic UDP relay.
func ParseTarget(host string) (string, error) {
	addr, err := net.ResolveUDPAddr("udp4", host)
	if err != nil {
		return "", fmt.Errorf("invalid address %q: %w", host, err)
	}
	if !addr.IP.IsMulticast() {
		return "", fmt.Errorf("address %q is not multicast", host)
	}
	return addr.String(), nil
}

// Serve streams one multicast group to one HTTP client. It blocks until the
// client disconnects. channelName/tokenID are used for session accounting.
func (u *Udpxy) Serve(w http.ResponseWriter, r *http.Request, host, channelName string, tokenID int64) {
	target, err := ParseTarget(host)
	if err != nil {
		http.Error(w, err.Error(), http.StatusBadRequest)
		return
	}

	group := u.acquire(target)
	sub := group.subscribe()
	if sub == nil {
		http.Error(w, "multicast group unavailable", http.StatusServiceUnavailable)
		return
	}

	session := u.mgr.Start(KindLive, clientIP(r), target, channelName, tokenID)
	defer func() {
		u.mgr.Close(session)
		group.unsubscribe(sub)
	}()

	w.Header().Set("Content-Type", "video/mp2t")
	w.Header().Set("Cache-Control", "no-store")
	w.Header().Set("X-Accel-Buffering", "no")
	w.WriteHeader(http.StatusOK)

	flusher, _ := w.(http.Flusher)
	if flusher != nil {
		flusher.Flush()
	}

	// Per-client write timeout: when a client behind a tunnel or on a weak network has its TCP
	// window stuck, a Write without timeout blocks forever (the session leaks and the group is
	// never reclaimed). 15s without progress counts as dead and the client is disconnected.
	rc := http.NewResponseController(w)

	ctx := r.Context()

	// Fail fast when the group never yields a packet (e.g. the host is not
	// on the IPTV network): otherwise players spin on a silent 200 stream.
	firstPacket := time.NewTimer(10 * time.Second)
	defer firstPacket.Stop()
	gotFirst := false

	// Write-path probe: the write rate is summarised every 10s; a single Write taking >500ms is
	// logged (the TCP send buffer is piling up because the peer cannot keep up; this tells which
	// side is stuck when the client is spinning while the server looks fine)
	var wBytes int64
	var wSlow, wOps int
	lastStats := time.Now()

	for {
		select {
		case <-ctx.Done():
			return
		case <-session.Done():
			// A new play request with the same token (a channel switch) has kicked this session: stop the
			// stream at once. Even when the old TCP connection is half dead from tunnel packet loss (the
			// RST was lost), this releases the bandwidth and the multicast subscription right away.
			log.Infof("session %s tok=%d kicked (token switched channel), served %.1fMB", session.ID, tokenID, float64(session.Bytes())/1e6)
			return
		case pkt, ok := <-sub:
			if !ok {
				// Group died (e.g. upstream left the IPTV network). The
				// client will report an error and the user can retry.
				log.Infof("session %s tok=%d: group %s closed underneath, served %.1fMB", session.ID, tokenID, target, float64(session.Bytes())/1e6)
				return
			}
			if !gotFirst {
				gotFirst = true
				firstPacket.Stop()
			}
			wStart := time.Now()
			_ = rc.SetWriteDeadline(time.Now().Add(15 * time.Second))
			if _, err := w.Write(pkt); err != nil {
				log.Infof("session %s tok=%d write failed after %.1fMB: %v", session.ID, tokenID, float64(session.Bytes())/1e6, err)
				return
			}
			if d := time.Since(wStart); d > 500*time.Millisecond {
				wSlow++
				log.Warnf("session %s tok=%d SLOW write %v (TCP backpressure?)", session.ID, tokenID, d)
			}
			wOps++
			wBytes += int64(len(pkt))
			session.addBytes(int64(len(pkt)))
			if flusher != nil {
				flusher.Flush()
			}
			if now := time.Now(); now.Sub(lastStats) >= 10*time.Second {
				log.Infof("session %s tok=%d tx %.2fMB/10s ops=%d slow=%d", session.ID, tokenID, float64(wBytes)/1e6, wOps, wSlow)
				wBytes, wSlow, wOps = 0, 0, 0
				lastStats = now
			}
		case <-firstPacket.C:
			log.Warnf("no data from group %s within 10s, dropping client %s", target, clientIP(r))
			return
		}
	}
}

// acquire returns the group for a target, joining the multicast membership on
// first use. A failed join yields a closed group; the next acquire retries.
func (u *Udpxy) acquire(target string) *mcastGroup {
	u.mu.Lock()
	defer u.mu.Unlock()

	if g, ok := u.groups[target]; ok {
		return g
	}

	g := &mcastGroup{owner: u, host: target, subs: make(map[chan []byte]struct{})}
	addr, err := net.ResolveUDPAddr("udp4", target)
	if err != nil {
		g.close()
		return g
	}
	g.groupIP = addr.IP
	conn, err := net.ListenMulticastUDP("udp4", u.iface, addr)
	if err != nil {
		log.WithError(err).Errorf("join multicast group %s failed", target)
		g.close()
		return g
	}
	g.conn = conn
	_ = conn.SetReadBuffer(1 << 20)
	// Guard against streams crossing over: Go's ListenMulticastUDP binds a wildcard socket
	// (0.0.0.0:port), and Linux defaults wildcard sockets to IP_MULTICAST_ALL=1, so such a socket
	// would receive the packets of every multicast group joined on this host, not only its own.
	// With several channels streaming at once each group's packets are copied into every group's
	// socket, and after the fan-out every HTTP stream ends up with other channels' TS mixed in
	// (measured: two interleaved CCs on the same PID, audio PTS jumping between two time bases by
	// 26s; the client decodes garbage, spins or SEGVs). So it is switched off explicitly
	// (IP_MULTICAST_ALL=49; other platforms have no such option, the setsockopt error is ignored
	// and readLoop's dst filtering is the fallback).
	if raw, err := conn.SyscallConn(); err == nil {
		_ = raw.Control(func(fd uintptr) {
			_ = syscall.SetsockoptInt(int(fd), syscall.IPPROTO_IP, 49 /* IP_MULTICAST_ALL */, 0)
		})
	}

	u.groups[target] = g
	go g.readLoop()
	go g.membershipKeepalive(addr)
	go g.rxStats()

	log.Debugf("joined multicast group %s", target)
	return g
}

// rxStats reports per-group receive rates every 10s. A zero-packet window is
// the smoking gun of upstream supply stalls (BRAS/ONT aging) — logged loud.
func (g *mcastGroup) rxStats() {
	t := time.NewTicker(10 * time.Second)
	defer t.Stop()
	for range t.C {
		if g.isClosed() {
			return
		}
		pkts := g.rxPkts.Swap(0)
		bytes := g.rxBytes.Swap(0)
		if pkts == 0 {
			log.Warnf("mcast %s: 0 packets in 10s window (upstream stalled?)", g.host)
		} else {
			log.Infof("mcast %s: %d pkts %.2fMB/10s", g.host, pkts, float64(bytes)/1e6)
		}
	}
}

func (g *mcastGroup) readLoop() {
	pc := ipv4.NewPacketConn(g.conn)
	_ = pc.SetControlMessage(ipv4.FlagDst, true)
	buf := make([]byte, 65536)
	for {
		n, cm, _, err := pc.ReadFrom(buf)
		if err != nil {
			if !g.isClosed() {
				log.WithError(err).Warnf("multicast read %s failed", g.host)
			}
			u_release(g)
			return
		}
		if n == 0 {
			continue
		}
		// Fallback against streams crossing over: with a wildcard bind and IP_MULTICAST_ALL semantics,
		// another group's packets can be delivered to this socket by mistake (on platforms where
		// IP_MULTICAST_ALL could not be switched off); they are dropped by their exact destination.
		if cm != nil && cm.Dst != nil && !cm.Dst.Equal(g.groupIP) {
			continue
		}

		payload := stripRTPHeader(buf[:n])
		g.rxPkts.Add(1)
		g.rxBytes.Add(int64(n))
		// Copy: packets outlive this iteration through subscriber buffers.
		pkt := make([]byte, len(payload))
		copy(pkt, payload)

		g.mu.Lock()
		if g.closed {
			g.mu.Unlock()
			return
		}
		for sub := range g.subs {
			select {
			case sub <- pkt:
			default:
				// Slow consumer: drop the packet instead of blocking the loop.
			}
		}
		g.mu.Unlock()
	}
}

// subscribe returns the subscriber channel, or nil when the group is closed.
func (g *mcastGroup) subscribe() chan []byte {
	g.mu.Lock()
	defer g.mu.Unlock()
	if g.closed {
		return nil
	}
	// 4096 packets is about 5.4MB, i.e. 4 seconds of headroom at a 10Mbps bitrate, so the write
	// jitter of tunnelled or weak-network clients does not drop packets straight away (the former
	// 256 packets were only 0.27s, and tunnelled clients broke up and stalled very easily).
	sub := make(chan []byte, 4096)
	g.subs[sub] = struct{}{}
	return sub
}

func (g *mcastGroup) unsubscribe(sub chan []byte) {
	g.mu.Lock()
	delete(g.subs, sub)
	last := len(g.subs) == 0 && !g.closed
	g.mu.Unlock()

	if !last {
		return
	}
	// Re-check before releasing: a new subscriber may have arrived between the empty check above
	// and this point (a race window). If so, skip the release and keep the group serving the
	// newcomer; otherwise the close would kill the newcomer's stream by mistake (a brief cut).
	if g.closeIfEmpty() {
		u_removeFromOwner(g)
	}
}

// closeIfEmpty atomically re-checks that the group still has no subscribers
// before tearing down. It returns false when a subscriber arrived inside the
// race window (or the group is already closed), leaving the group alive.
func (g *mcastGroup) closeIfEmpty() bool {
	g.mu.Lock()
	if g.closed || len(g.subs) > 0 {
		g.mu.Unlock()
		return false
	}
	g.closed = true
	conn := g.conn
	subs := g.subs
	g.subs = make(map[chan []byte]struct{})
	g.mu.Unlock()

	// Close only, without setting it to nil: readLoop reads g.conn concurrently without a lock
	// (the Close wakes it so it exits). Assigning nil would be a data race with that, and would
	// make readLoop deref nil and panic on its next round, taking the whole process down.
	if conn != nil {
		_ = conn.Close()
	}
	for sub := range subs { // subs is necessarily empty on this path; the loop is kept in case the semantics change later
		close(sub)
	}
	return true
}

func (g *mcastGroup) isClosed() bool {
	g.mu.Lock()
	defer g.mu.Unlock()
	return g.closed
}

// close tears the group down once: leaves multicast and wakes all subscribers.
func (g *mcastGroup) close() {
	g.mu.Lock()
	defer g.mu.Unlock()
	if g.closed {
		return
	}
	g.closed = true
	if g.conn != nil {
		_ = g.conn.Close()
	}
	for sub := range g.subs {
		close(sub)
	}
	g.subs = make(map[chan []byte]struct{})
}

// membershipKeepalive periodically re-asserts the group membership so the
// kernel emits a fresh IGMP report. Upstream IPTV gear (BRAS / ONT IGMP
// snooping) ages out forwarding entries; when the periodic router query or
// our report is lost the group goes silent mid-stream — observed as streams
// dying ~30s..2min after a channel switch on some devices. A leave+rejoin
// forces an immediate report; the in-kernel window is two syscalls wide so
// at most a couple of TS packets drop, imperceptible in the player.
func (g *mcastGroup) membershipKeepalive(addr *net.UDPAddr) {
	if g.owner == nil || g.owner.iface == nil {
		return // dev hosts (default iface) don't need this
	}
	t := time.NewTicker(45 * time.Second)
	defer t.Stop()
	for range t.C {
		if g.isClosed() {
			return
		}
		g.mu.Lock()
		conn := g.conn
		g.mu.Unlock()
		if conn == nil {
			return
		}
		pc := ipv4.NewPacketConn(conn)
		_ = pc.LeaveGroup(g.owner.iface, addr)
		_ = pc.JoinGroup(g.owner.iface, addr)
	}
}

// CountGroups reports joined groups (diagnostics).
func (u *Udpxy) CountGroups() int {
	u.mu.Lock()
	defer u.mu.Unlock()
	return len(u.groups)
}

// u_release shuts a group down unconditionally and removes it from its owning
// Udpxy so a later acquire can retry the join. Used by the readLoop error path
// (upstream died). It is a free function to keep the lock order obvious:
// g.mu is never held while taking owner.mu.
func u_release(g *mcastGroup) {
	g.close()
	u_removeFromOwner(g)
}

func u_removeFromOwner(g *mcastGroup) {
	if g.owner != nil {
		g.owner.mu.Lock()
		if cur, ok := g.owner.groups[g.host]; ok && cur == g {
			delete(g.owner.groups, g.host)
		}
		g.owner.mu.Unlock()
		log.Debugf("left multicast group %s", g.host)
	}
}
