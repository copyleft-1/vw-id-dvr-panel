package main

import (
	"bytes"
	"encoding/json"
	"fmt"
	"image"
	"image/color"
	"image/jpeg"
	"math"
	"net/http"
	"os"
	"sort"
	"strconv"
	"strings"
	"sync"
	"time"
	_ "embed"
)

var buildVersion = "dev"

//go:embed dvr.html
var pageHTML []byte

type Item struct {
	Name   string `json:"name"`
	Cat    string `json:"cat"`
	TS     int64  `json:"ts"`
	Size   int64  `json:"size"`
	Dur    int    `json:"dur"`
	Locked bool   `json:"locked"`
}

type Config struct {
	Source string `json:"source"`
	SSID   string `json:"ssid"`
	Pass   string `json:"pass"`
}

var (
	cfgFile string
	wifiMu  sync.Mutex
	wifiCfg = Config{Source: "demo", SSID: "DDPAI_MINI3S_XXXX"}
)

func saveConfig() {
	if cfgFile == "" {
		return
	}
	b, _ := json.Marshal(wifiCfg)
	os.WriteFile(cfgFile, b, 0644)
}

func wifiHandler(w http.ResponseWriter, r *http.Request) {
	wifiMu.Lock()
	defer wifiMu.Unlock()
	if r.Method == "POST" {
		var in struct {
			SSID string `json:"ssid"`
			Pass string `json:"pass"`
		}
		if err := json.NewDecoder(r.Body).Decode(&in); err == nil {
			in.SSID = strings.TrimSpace(in.SSID)
			if in.SSID != "" {
				wifiCfg.SSID = in.SSID
				wifiCfg.Pass = in.Pass
				saveConfig()
			}
		}
	}
	writeJSON(w, map[string]string{"ssid": wifiCfg.SSID, "pass": wifiCfg.Pass})
}

type store struct {
	mu       sync.Mutex
	source   string
	settings map[string]string
	items    []Item
	sdUsed   int
	sdTotal  int
	rear     bool
}

var st = &store{
	source: "demo",
	settings: map[string]string{
		"mic":      "1",
		"watermark": "1",
		"res":      "1080p",
		"loop":     "1",
		"evtSens":  "中",
		"parkSens": "关闭",
	},
	sdUsed:  22,
	sdTotal: 62,
	rear:    false,
}

func ts(s string) int64 {
	t, _ := time.ParseInLocation("2006-01-02 15:04:05", s, time.Local)
	return t.Unix()
}

func initDemo() {
	st.items = []Item{
		{Name: "NOR_20261215_170000.mp4", Cat: "nor", TS: ts("2026-12-15 17:00:00"), Size: 152*1024*1024, Dur: 180},
		{Name: "NOR_20261215_170100.mp4", Cat: "nor", TS: ts("2026-12-15 17:01:00"), Size: 148*1024*1024, Dur: 180},
		{Name: "NOR_20261215_170400.mp4", Cat: "nor", TS: ts("2026-12-15 17:04:00"), Size: 151*1024*1024, Dur: 180},
		{Name: "NOR_20261215_170700.mp4", Cat: "nor", TS: ts("2026-12-15 17:07:00"), Size: 96*1024*1024, Dur: 120},
		{Name: "EVT_20261215_165512.mp4", Cat: "evt", TS: ts("2026-12-15 16:55:12"), Size: 61*1024*1024, Dur: 60},
		{Name: "PHO_20261215_165800.jpg", Cat: "pho", TS: ts("2026-12-15 16:58:00"), Size: 3*1024*1024},
		{Name: "PHO_20261215_165936.jpg", Cat: "pho", TS: ts("2026-12-15 16:59:36"), Size: 3*1024*1024},
	}
}

func nowItem(cat, prefix, ext string) Item {
	t := time.Now()
	name := fmt.Sprintf("%s_%s%s", prefix, t.Format("20060102_150405"), ext)
	it := Item{Name: name, Cat: cat, TS: t.Unix(), Size: 3 * 1024 * 1024}
	if cat != "pho" {
		it.Dur = 30
		it.Size = 61 * 1024 * 1024
	}
	return it
}

// ---------------- 模拟画面 ----------------

var bars = []color.RGBA{
	{228, 24, 24, 255},
	{0, 190, 60, 255},
	{244, 222, 32, 255},
	{22, 32, 220, 255},
	{228, 40, 220, 255},
	{20, 220, 230, 255},
}

func clamp(v, lo, hi int) int {
	if v < lo {
		return lo
	}
	if v > hi {
		return hi
	}
	return v
}

func liveFrame(w, h, n int) image.Image {
	img := image.NewRGBA(image.Rect(0, 0, w, h))
	bw := w / len(bars)
	for y := 0; y < h; y++ {
		for x := 0; x < w; x++ {
			c := bars[clamp(x/bw, 0, len(bars)-1)]
			// 斜向扫描光带
			phase := (x + y + n*9) % 260
			if phase < 5 {
				c = color.RGBA{255, 255, 255, 255}
			} else if phase >= 5 && phase < 16 {
				d := float64(phase-5) / 11.0
				c = color.RGBA{uint8(float64(c.R)*(0.45+0.55*d) + 140*(1-d)), uint8(float64(c.G)*(0.45+0.55*d) + 140*(1-d)), uint8(float64(c.B)*(0.45+0.55*d) + 140*(1-d)), 255}
			}
			img.SetRGBA(x, y, c)
		}
	}
	// 右下角滚动棋盘格
	bs := 22
	bx0 := w - 320
	by0 := h - 190
	off := (n * 6) % (bs * 2)
	for gy := 0; gy < 8; gy++ {
		for gx := 0; gx < 12; gx++ {
			if (gx+gy)%2 == 0 {
				x0 := bx0 + gx*bs + off - bs*2
				y0 := by0 + gy*bs
				for y := y0; y < y0+bs && y < h; y++ {
					for x := x0; x < x0+bs; x++ {
						if x >= bx0 && x < w && y >= 0 {
							img.SetRGBA(x, y, color.RGBA{190, 190, 190, 255})
						}
					}
				}
			}
		}
	}
	// 移动小方块
	s := 12
	sx := (n * 7) % (w - s)
	sy := h/2 + int(60*math.Sin(float64(n)/9.0))
	for y := sy; y < sy+s && y < h; y++ {
		for x := sx; x < sx+s && x < w; x++ {
			if x >= 0 && y >= 0 {
				img.SetRGBA(x, y, color.RGBA{250, 250, 250, 255})
			}
		}
	}
	return img
}

func thumbFrame(name string, w, h int) image.Image {
	img := image.NewRGBA(image.Rect(0, 0, w, h))
	var hsh uint32 = 2166136261
	for i := 0; i < len(name); i++ {
		hsh ^= uint32(name[i])
		hsh *= 16777619
	}
	if strings.HasPrefix(name, "PHO_") {
		// 照片：天空渐变 + 地面
		for y := 0; y < h; y++ {
			for x := 0; x < w; x++ {
				t := float64(y) / float64(h)
				r := uint8(60 + 110*t)
				g := uint8(110 + 90*t)
				b := uint8(170 - 60*t)
				if y > h*62/100 {
					r, g, b = 70, 92, 70
				}
				img.SetRGBA(x, y, color.RGBA{r, g, b, 255})
			}
		}
		return img
	}
	bw := w / len(bars)
	shift := int(hsh % uint32(len(bars)))
	for y := 0; y < h; y++ {
		for x := 0; x < w; x++ {
			c := bars[(clamp(x/bw, 0, len(bars)-1)+shift)%len(bars)]
			// 顶部色带
			if y < h/6 {
				c = color.RGBA{uint8(c.R/2 + 60), uint8(c.G/2 + 40), uint8(c.B/2 + 40), 255}
			}
			img.SetRGBA(x, y, c)
		}
	}
	return img
}

func encodeJPG(img image.Image, q int) []byte {
	var b bytes.Buffer
	jpeg.Encode(&b, img, &jpeg.Options{Quality: q})
	return b.Bytes()
}

// ---------------- 接口 ----------------

func writeJSON(w http.ResponseWriter, v interface{}) {
	w.Header().Set("Content-Type", "application/json; charset=utf-8")
	w.Header().Set("Cache-Control", "no-store")
	json.NewEncoder(w).Encode(v)
}

func statusHandler(w http.ResponseWriter, r *http.Request) {
	st.mu.Lock()
	defer st.mu.Unlock()
	counts := map[string]int{}
	for _, it := range st.items {
		counts[it.Cat]++
	}
	writeJSON(w, map[string]interface{}{
		"connected": true,
		"mode":      st.source,
		"state":     "普通录像中",
		"fw":        "DEMO",
		"app":       "1.0.0",
		"build":     buildVersion,
		"sd": map[string]interface{}{
			"used": st.sdUsed, "total": st.sdTotal, "status": "无异常",
		},
		"rear":   st.rear,
		"counts": counts,
	})
}

func settingsHandler(w http.ResponseWriter, r *http.Request) {
	st.mu.Lock()
	defer st.mu.Unlock()
	if r.Method == "POST" {
		var in map[string]string
		if err := json.NewDecoder(r.Body).Decode(&in); err == nil {
			for k, v := range in {
				if _, ok := st.settings[k]; ok {
					st.settings[k] = v
				}
			}
		}
	}
	out := map[string]string{}
	for k, v := range st.settings {
		out[k] = v
	}
	writeJSON(w, out)
}

func filesHandler(w http.ResponseWriter, r *http.Request) {
	cat := r.URL.Query().Get("cat")
	if cat == "" {
		cat = "nor"
	}
	page, _ := strconv.Atoi(r.URL.Query().Get("page"))
	if page < 1 {
		page = 1
	}
	const pageSize = 12

	st.mu.Lock()
	list := make([]Item, 0, len(st.items))
	for _, it := range st.items {
		if it.Cat == cat {
			list = append(list, it)
		}
	}
	st.mu.Unlock()
	sort.Slice(list, func(i, j int) bool { return list[i].TS > list[j].TS })
	total := len(list)
	pages := (total + pageSize - 1) / pageSize
	if pages == 0 {
		pages = 1
	}
	if page > pages {
		page = pages
	}
	lo := (page - 1) * pageSize
	hi := lo + pageSize
	if hi > total {
		hi = total
	}
	items := list[lo:hi]
	if items == nil {
		items = []Item{}
	}
	writeJSON(w, map[string]interface{}{
		"total": total, "page": page, "pages": pages, "items": items,
	})
}

func itemHandler(w http.ResponseWriter, r *http.Request) {
	st.mu.Lock()
	items := append([]Item(nil), st.items...)
	st.mu.Unlock()
	name := r.URL.Query().Get("name")
	switch r.URL.Path {
	case "/api/thumb":
		img := thumbFrame(name, 480, 270)
		w.Header().Set("Content-Type", "image/jpeg")
		w.Header().Set("Cache-Control", "public, max-age=3600")
		w.Write(encodeJPG(img, 78))
	case "/api/media":
		for _, it := range items {
			if it.Name == name {
				if it.Cat == "pho" {
					img := thumbFrame(name, 1280, 720)
					w.Header().Set("Content-Type", "image/jpeg")
					w.Write(encodeJPG(img, 88))
					return
				}
				// 真机模式在这里代理记录仪的录像文件；demo 模式由前端画布模拟回放
				http.Error(w, "demo", http.StatusNotFound)
				return
			}
		}
		http.NotFound(w, r)
	}
}

func liveHandler(w http.ResponseWriter, r *http.Request) {
	fl, ok := w.(http.Flusher)
	if !ok {
		http.Error(w, "no flush", 500)
		return
	}
	w.Header().Set("Content-Type", "multipart/x-mixed-replace; boundary=frame")
	w.Header().Set("Cache-Control", "no-store")
	w.Header().Set("Pragma", "no-cache")
	n := 0
	for {
		select {
		case <-r.Context().Done():
			return
		default:
		}
		img := liveFrame(640, 360, n)
		b := encodeJPG(img, 68)
		fmt.Fprintf(w, "--frame\r\nContent-Type: image/jpeg\r\nContent-Length: %d\r\n\r\n", len(b))
		w.Write(b)
		fmt.Fprint(w, "\r\n")
		fl.Flush()
		n++
		time.Sleep(220 * time.Millisecond)
	}
}

func actionHandler(w http.ResponseWriter, r *http.Request) {
	if r.Method != "POST" {
		http.Error(w, "POST only", 405)
		return
	}
	do := r.URL.Query().Get("do")
	// 也支持 JSON body {"do":"..."}
	if do == "" {
		var in struct {
			Do string `json:"do"`
		}
		json.NewDecoder(r.Body).Decode(&in)
		do = in.Do
	}
	st.mu.Lock()
	defer st.mu.Unlock()
	switch do {
	case "snap":
		it := nowItem("pho", "PHO", ".jpg")
		st.items = append(st.items, it)
		st.sdUsed = clamp(st.sdUsed+1, 0, st.sdTotal)
		writeJSON(w, map[string]interface{}{"ok": true, "item": it})
	case "emergency":
		it := nowItem("evt", "EVT", ".mp4")
		st.items = append(st.items, it)
		st.sdUsed = clamp(st.sdUsed+1, 0, st.sdTotal)
		writeJSON(w, map[string]interface{}{"ok": true, "item": it})
	case "delete":
		var in struct {
			Names []string `json:"names"`
		}
		json.NewDecoder(r.Body).Decode(&in)
		del := map[string]bool{}
		for _, n := range in.Names {
			del[n] = true
		}
		keep := st.items[:0]
		for _, it := range st.items {
			if del[it.Name] && !it.Locked {
				continue
			}
			keep = append(keep, it)
		}
		st.items = keep
		writeJSON(w, map[string]interface{}{"ok": true})
	case "lock":
		var in struct {
			Names  []string `json:"names"`
			Locked bool     `json:"locked"`
		}
		json.NewDecoder(r.Body).Decode(&in)
		set := map[string]bool{}
		for _, n := range in.Names {
			set[n] = true
		}
		for i := range st.items {
			if set[st.items[i].Name] {
				st.items[i].Locked = in.Locked
			}
		}
		writeJSON(w, map[string]interface{}{"ok": true})
	case "format":
		st.items = nil
		st.sdUsed = 0
		writeJSON(w, map[string]interface{}{"ok": true})
	case "reset":
		for k, v := range map[string]string{"mic": "1", "watermark": "1", "res": "1080p", "loop": "1", "evtSens": "中", "parkSens": "关闭"} {
			st.settings[k] = v
		}
		writeJSON(w, map[string]interface{}{"ok": true})
	case "synctime":
		writeJSON(w, map[string]interface{}{"ok": true, "time": time.Now().Format("2006-01-02 15:04:05")})
	default:
		http.Error(w, "unknown action", 400)
	}
}

func main() {
	cfgPath := "/data/dvr-panel/config.json"
	if len(os.Args) > 1 {
		cfgPath = os.Args[1]
	}
	cfgFile = cfgPath
	if b, err := os.ReadFile(cfgPath); err == nil {
		var c Config
		if json.Unmarshal(b, &c) == nil {
			if c.Source != "" {
				st.source = c.Source
			}
			if c.SSID != "" {
				wifiCfg.SSID = c.SSID
				wifiCfg.Pass = c.Pass
			}
		}
	}
	initDemo()

	mux := http.NewServeMux()
	mux.HandleFunc("/", func(w http.ResponseWriter, r *http.Request) {
		if r.URL.Path != "/" {
			http.NotFound(w, r)
			return
		}
		w.Header().Set("Content-Type", "text/html; charset=utf-8")
		w.Header().Set("Cache-Control", "no-store")
		w.Write(pageHTML)
	})
	mux.HandleFunc("/api/status", statusHandler)
	mux.HandleFunc("/api/settings", settingsHandler)
	mux.HandleFunc("/api/files", filesHandler)
	mux.HandleFunc("/api/thumb", itemHandler)
	mux.HandleFunc("/api/media", itemHandler)
	mux.HandleFunc("/api/live", liveHandler)
	mux.HandleFunc("/api/action", actionHandler)
	mux.HandleFunc("/api/wifi", wifiHandler)

	addr := ":8090"
	if v := os.Getenv("DVR_ADDR"); v != "" {
		addr = v
	}
	fmt.Println("dvr-panel listening on", addr)
	if err := http.ListenAndServe(addr, mux); err != nil {
		fmt.Fprintf(os.Stderr, "server: %v\n", err)
		os.Exit(1)
	}
}