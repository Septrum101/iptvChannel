package proxy

import (
	"strings"
	"testing"
	"time"
)

func TestCompleteAiredLookback(t *testing.T) {
	const upstream = "http://zxhk.scmcc.sctv.com:8089/yst.lookback.scmobile.com/223.87.21.116:8080/ysten-business/lookback/cctv-2/20261114112000/20261114113800/726437872.m3u8"
	const body = "#EXTM3U\n#EXT-X-TARGETDURATION:10\n#EXTINF:10.0,\nseg0.ts\n"

	// 已播完（结束时间已过）：补 ENDLIST
	got := completeAiredLookback(body, upstream)
	if !strings.Contains(got, "#EXT-X-ENDLIST") {
		t.Fatalf("aired lookback should gain ENDLIST, got:\n%s", got)
	}
	// 已有 ENDLIST：不动
	if got := completeAiredLookback(body+"#EXT-X-ENDLIST\n", upstream); strings.Count(got, "#EXT-X-ENDLIST") != 1 {
		t.Fatalf("existing ENDLIST must not be duplicated")
	}
	// 非 lookback URL：不动
	if got := completeAiredLookback(body, "http://example.com/live.m3u8"); strings.Contains(got, "#EXT-X-ENDLIST") {
		t.Fatalf("non-lookback URL must not gain ENDLIST")
	}
	// 未播完（结束时间在未来）：不动
	future := time.Now().In(time.FixedZone("CST", 8*3600)).Add(time.Hour).Format("20060102150405")
	pending := strings.Replace(upstream, "20261114113800", future, 1)
	if got := completeAiredLookback(body, pending); strings.Contains(got, "#EXT-X-ENDLIST") {
		t.Fatalf("not-yet-aired lookback must not gain ENDLIST")
	}
}
