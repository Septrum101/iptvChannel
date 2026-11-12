package proxy

import (
	"encoding/binary"
	"net"
	"net/http"
)

// stripRTPHeader returns the MPEG-TS payload of an RTP packet. When the
// packet is raw TS already (sync byte 0x47) it passes through unchanged.
func stripRTPHeader(pkt []byte) []byte {
	if len(pkt) < 12 {
		return pkt
	}
	if pkt[0] == 0x47 { // raw MPEG-TS
		return pkt
	}
	if pkt[0]>>6 != 2 { // not RTP v2
		return pkt
	}

	off := 12 + 4*int(pkt[0]&0x0F)
	if pkt[0]&0x10 != 0 { // header extension present (V/P/X/CC byte)
		if len(pkt) < off+4 {
			return pkt
		}
		off += 4 + 4*int(binary.BigEndian.Uint16(pkt[off+2:off+4]))
	}
	if off >= len(pkt) {
		return pkt
	}
	return pkt[off:]
}

func clientIP(r *http.Request) string {
	host, _, err := net.SplitHostPort(r.RemoteAddr)
	if err != nil {
		return r.RemoteAddr
	}
	return host
}
