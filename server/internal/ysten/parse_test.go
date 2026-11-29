package ysten

import (
	"fmt"
	"os"
	"strings"
	"testing"
	"time"
)

func TestParseChlist(t *testing.T) {
	body, err := os.ReadFile("testdata/chlist_live.json")
	if err != nil {
		t.Fatalf("read fixture: %v", err)
	}

	channels, err := parseChlist(body)
	if err != nil {
		t.Fatalf("parseChlist: %v", err)
	}

	if len(channels) != 100 {
		t.Errorf("channels = %d, want 100", len(channels))
	}

	first := channels[0]
	if first.UUID != "ysten-cctv-1" || first.Name != "CCTV-1" {
		t.Errorf("first channel = %+v", first)
	}
	if first.Category != "央视" {
		t.Errorf("CCTV-1 category = %q, want 央视", first.Category)
	}
	if first.MulticastHost != "239.11.0.65:5140" {
		t.Errorf("CCTV-1 multicast host = %q, want 239.11.0.65:5140", first.MulticastHost)
	}
	if first.TimeShiftAlias == "" {
		t.Error("CCTV-1 timeshift alias should be extracted")
	}
	if !first.Enabled {
		t.Error("channels should default to enabled")
	}
	if len(first.Resolutions) != 1 || first.Resolutions[0].Name != "标清" {
		t.Errorf("CCTV-1 resolutions = %+v", first.Resolutions)
	}

	// Category coverage sanity.
	cats := map[string]int{}
	for _, ch := range channels {
		cats[ch.Category]++
	}
	for _, want := range []string{"央视", "卫视", "本地", "4K", "其他"} {
		if cats[want] == 0 {
			t.Errorf("category %q has no channels", want)
		}
	}
}

// Upstream tags the satellite channels it does not feature as
// OtherSatelliteTV; their name must put them back into the Satellite category.
func TestSatelliteChannelsByName(t *testing.T) {
	body, err := os.ReadFile("testdata/chlist_live.json")
	if err != nil {
		t.Fatalf("read fixture: %v", err)
	}
	channels, err := parseChlist(body)
	if err != nil {
		t.Fatalf("parseChlist: %v", err)
	}

	categoryByName := map[string]string{}
	for _, ch := range channels {
		categoryByName[ch.Name] = ch.Category
	}

	want := map[string]string{
		"云南卫视":   "卫视",
		"延边卫视":   "卫视",
		"安多卫视":   "卫视",
		"兵团卫视高清": "卫视",
		"康巴卫视":   "卫视",
		// Same upstream bucket, but not satellite channels: keep their category.
		"四川经济": "本地",
		"优购物":  "本地",
		"睛彩竞技": "其他",
		// A true 4K tier still wins over the satellite category.
		"北京卫视4K": "4K",
	}
	for name, category := range want {
		if got := categoryByName[name]; got != category {
			t.Errorf("%s category = %q, want %q", name, got, category)
		}
	}
}

func TestParseChlistError(t *testing.T) {
	body := `{"resultCode":"COS-900","resultMessage":"无可用结果","content":{}}`
	if _, err := parseChlist([]byte(body)); err == nil {
		t.Fatal("expected error for COS-900")
	}
}

func TestParsePglist(t *testing.T) {
	start := time.Unix(1794394800, 0) // from the real capture
	end := time.Unix(1794396720, 0)

	fixture := fmt.Sprintf(`{
	  "resultCode": "000",
	  "resultMessage": "成功",
	  "content": [
	    {
	      "playDate": 1794412800,
	      "programs": [
	        {
	          "programId": 725305214,
	          "programName": "新闻联播",
	          "startTime": %d,
	          "endTime": %d,
	          "urlType": "replay",
	          "mediaType": "replay",
	          "resolution": [
	            {
	              "url": "http://zxhk.scmcc.sctv.com:8089/yst.lookback.scmobile.com/223.87.21.116:8080/ysten-business/lookback/ysten-cctv-1/20261111190000/20261111193000/725305214.m3u8",
	              "multicastUrl": "rtp://239.11.0.65:5140?channelFECPort=5142",
	              "timeShiftAlias": "rtsp://223.87.18.62:1556/11111111/ch19052405404444840887"
	            }
	          ]
	        },
	        {
	          "programId": 725305999,
	          "programName": "焦点访谈",
	          "startTime": %d,
	          "endTime": %d,
	          "urlType": "none",
	          "mediaType": "none",
	          "resolution": []
	        }
	      ]
	    }
	  ]
	}`, start.Unix(), end.Unix(), end.Unix(), end.Unix()+1800)

	programs, err := parsePglist([]byte(fixture), "ysten-cctv-1")
	if err != nil {
		t.Fatalf("parsePglist: %v", err)
	}
	if len(programs) != 2 {
		t.Fatalf("programs = %d, want 2", len(programs))
	}

	p := programs[0]
	if p.Name != "新闻联播" || p.ChannelUUID != "ysten-cctv-1" {
		t.Errorf("program[0] = %+v", p)
	}
	if p.Date != start.Format("2006-01-02") {
		t.Errorf("program[0].Date = %q", p.Date)
	}
	if !strings.Contains(p.CatchupURL, "725305214.m3u8") {
		t.Errorf("replay program should carry a catchup URL, got %q", p.CatchupURL)
	}

	if programs[1].CatchupURL != "" {
		t.Error("unaired program should have no catchup URL")
	}
}

func TestMulticastHost(t *testing.T) {
	cases := map[string]string{
		"rtp://239.11.0.65:5140?ChannelFCCPort=8027&ChannelFCCIP=183.223.164.65&channelFECPort=5142": "239.11.0.65:5140",
		"rtp://239.12.1.1:5140": "239.12.1.1:5140",
		"":                       "",
		"not-a-url":              "",
	}
	for in, want := range cases {
		if got := multicastHost(in); got != want {
			t.Errorf("multicastHost(%q) = %q, want %q", in, got, want)
		}
	}
}
