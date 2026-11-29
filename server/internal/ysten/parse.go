package ysten

import (
	"fmt"
	"net/url"
	"strings"
	"time"

	"github.com/Septrum101/iptvChannel/internal/model"
)

// categoryByActionType maps the upstream channel actionType to a local category.
var categoryByActionType = map[string]string{
	"cctv":            model.CategoryCCTV,
	"HotSatelliteTV":  model.CategorySat,
	"OtherSatelliteTV": model.CategoryLocal,
	"HDChannels":      model.CategoryUHD,
}

// mapCategory derives the category from the upstream actionType. Upstream files
// the satellite channels it does not feature (Yunnan, Yanbian, Anduo, Bingtuan and Kangba TV)
// under OtherSatelliteTV next to local, shopping and kids channels, so the
// name is the only signal that returns them to the Satellite category. A true 4K tier still
// overrides this later in parseChlist.
func mapCategory(actionType, name string) string {
	if strings.Contains(name, "卫视") {
		return model.CategorySat
	}
	if c, ok := categoryByActionType[actionType]; ok {
		return c
	}
	return model.CategoryOther
}

// multicastHost extracts "239.11.0.65:5140" from URLs like
// "rtp://239.11.0.65:5140?ChannelFCCPort=8027&channelFECPort=5142".
// FCC/FEC capability params are dropped on purpose: the main 5140 stream
// carries the playable MPEG-TS.
func multicastHost(raw string) string {
	if raw == "" {
		return ""
	}
	u, err := url.Parse(raw)
	if err != nil || u.Host == "" {
		return ""
	}
	return u.Host
}

// parseChlist converts a raw chlist payload into domain channels.
func parseChlist(body []byte) ([]model.Channel, error) {
	var resp chlistResponse
	if err := decodeJSON(body, &resp); err != nil {
		return nil, fmt.Errorf("decode chlist: %w", err)
	}
	if resp.ResultCode != "000" {
		return nil, fmt.Errorf("chlist upstream error %s: %s", resp.ResultCode, resp.ResultMessage)
	}

	channels := make([]model.Channel, 0, len(resp.Content.Channels))
	for _, uc := range resp.Content.Channels {
		ch := model.Channel{
			UUID:          uc.UUID,
			Name:          uc.Name,
			Num:           uc.Num,
			Category:      mapCategory(uc.ActionType, uc.Name),
			MulticastHost: multicastHost(uc.LivePlayURL),
			IsShowBack:    uc.IsShowBack == 1,
			SortNum:       uc.SortNum,
			Enabled:       true,
		}
		for _, ur := range uc.Resolution {
			if ur.URL == "" && ur.MulticastURL == "" {
				continue
			}
			ch.Resolutions = append(ch.Resolutions, model.Resolution{
				Name:          ur.Name,
				URL:           ur.URL,
				MulticastHost: multicastHost(orDefault(ur.URL, ur.MulticastURL)),
			})
			if ur.TimeShiftAlias != "" {
				ch.TimeShiftAlias = ur.TimeShiftAlias
			}
			// Only a true 4K tier goes into the "4K" category; the "ultra-clear" (HD) tier keeps the channel's own category.
			if strings.Contains(ur.Name, "4K") {
				ch.Category = model.CategoryUHD
			}
		}
		if len(ch.Resolutions) == 0 {
			// Channels without any playable resolution are useless downstream.
			continue
		}
		channels = append(channels, ch)
	}

	if len(channels) == 0 {
		return nil, fmt.Errorf("chlist returned no playable channels (code %s)", resp.ResultCode)
	}
	return channels, nil
}

// parsePglist converts a raw pglist payload into domain programs.
// Catchup URLs are only present on already-aired ("replay") programs.
func parsePglist(body []byte, uuid string) ([]model.Program, error) {
	var resp pglistResponse
	if err := decodeJSON(body, &resp); err != nil {
		return nil, fmt.Errorf("decode pglist: %w", err)
	}
	if resp.ResultCode != "000" {
		return nil, fmt.Errorf("pglist upstream error %s: %s", resp.ResultCode, resp.ResultMessage)
	}

	var programs []model.Program
	for _, day := range resp.Content {
		for _, up := range day.Programs {
			p := model.Program{
				ChannelUUID: uuid,
				Date:        time.Unix(up.StartTime, 0).Format("2006-01-02"),
				Name:        up.ProgramName,
				Start:       up.StartTime,
				End:         up.EndTime,
			}
			if isReplay(up.MediaType, up.URLType) {
				p.CatchupURL = catchupURL(up.Resolution)
			}
			programs = append(programs, p)
		}
	}
	return programs, nil
}

func isReplay(mediaType, urlType string) bool {
	return strings.EqualFold(mediaType, "replay") || strings.EqualFold(urlType, "replay")
}

func catchupURL(resolutions []upstreamResolution) string {
	for _, r := range resolutions {
		if u := orDefault(r.URL, r.BackPlayURL); u != "" {
			return stripParams(u)
		}
	}
	return ""
}

func orDefault(v, fallback string) string {
	if v != "" {
		return v
	}
	return fallback
}

// stripParams removes everything after "|" (player hints) from a URL.
func stripParams(u string) string {
	if i := strings.IndexByte(u, '|'); i >= 0 {
		return u[:i]
	}
	return u
}
