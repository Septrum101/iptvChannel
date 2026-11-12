// Package ysten implements the single upstream source: the Sichuan Telecom
// ysten "taipan" EPG platform (chlist + pglist).
package ysten

// chlistResponse mirrors GET {host}chlist.
type chlistResponse struct {
	ResultCode    string `json:"resultCode"`
	ResultMessage string `json:"resultMessage"`
	Content       struct {
		Category  upstreamCategory `json:"category"`
		Channels  []upstreamChannel `json:"channels"`
	} `json:"content"`
}

type upstreamCategory struct {
	CatgID   int                `json:"catgId"`
	CatgName string             `json:"catgName"`
	SubCatgs []upstreamCategory `json:"subCatgs"`
}

type upstreamChannel struct {
	UUID              string               `json:"uuid"`
	Name              string               `json:"name"`
	Num               string               `json:"num"`
	LivePlayURL       string               `json:"livePlayUrl"`
	ActionType        string               `json:"actionType"`
	IsShowBack        int                  `json:"isShowBack"`
	SortNum           int                  `json:"sortNum"`
	DefaultResolution string               `json:"defaultResolution"`
	Resolution        []upstreamResolution `json:"resolution"`
}

type upstreamResolution struct {
	UUID           string `json:"uuid"`
	Name           string `json:"name"`
	URL            string `json:"url"`
	MulticastURL   string `json:"multicastUrl"`
	BackPlayURL    string `json:"backPlayUrl"`
	TimeShiftAlias string `json:"timeShiftAlias"`
	TimeShiftRule  string `json:"timeShiftRule"`
}

// pglistResponse mirrors GET {host}pglist.
type pglistResponse struct {
	ResultCode    string `json:"resultCode"`
	ResultMessage string `json:"resultMessage"`
	Content       []struct {
		PlayDate int64              `json:"playDate"`
		Programs []upstreamProgram  `json:"programs"`
	} `json:"content"`
}

type upstreamProgram struct {
	ProgramID   int64                `json:"programId"`
	ProgramName string               `json:"programName"`
	StartTime   int64                `json:"startTime"`
	EndTime     int64                `json:"endTime"`
	URLType     string               `json:"urlType"`
	MediaType   string               `json:"mediaType"`
	Resolution  []upstreamResolution `json:"resolution"`
}
