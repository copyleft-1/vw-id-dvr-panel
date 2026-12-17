package dvr;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 盯盯拍 MINI3S 真机接入：车机 wlan1 通过 wpa_supplicant 连接记录仪热点，
 * HTTP 走 193.168.0.1（记录仪 DHCP 网段为 193.168.0.0/24）。
 */
final class DdpaiClient implements DvrAdapter {
    static final String HOST = "193.168.0.1";
    static final String SSID = "DDPAI_MINI3S_XXXX";
    static final String WIFI_SCRIPT_PATH = "/tmp/dvr-wifi.sh";
    static final String CONFIG_PATH = "/data/dvr-panel-agent/dvr.conf";
    private final String ssid;
    private final String pass;

    private static final String WIFI_SCRIPT = "#!/bin/sh\n"
            + "SSID='__SSID_SQ__'\n"
            + "PASS='__PASS_SQ__'\n"
            + "CTRL=/tmp/dvr_ctrl\n"
            + "CONF=/tmp/dvr_wpa.conf\n"
            + "LOG=/tmp/dvr_wpa.log\n"
            + "PIDF=/tmp/dvr_wpa.pid\n"
            + "WCLI='/usr/sbin/wpa_cli -p /tmp/dvr_ctrl -i wlan1'\n"
            + "fw_up() {\n"
            + "  iptables -C OUTPUT -o wlan1 -j ACCEPT 2>/dev/null || iptables -I OUTPUT 1 -o wlan1 -j ACCEPT 2>/dev/null\n"
            + "  iptables -C INPUT -i wlan1 -j ACCEPT 2>/dev/null || iptables -I INPUT 1 -i wlan1 -j ACCEPT 2>/dev/null\n"
            + "}\n"
            + "fw_down() {\n"
            + "  while iptables -D OUTPUT -o wlan1 -j ACCEPT 2>/dev/null; do :; done\n"
            + "  while iptables -D INPUT -i wlan1 -j ACCEPT 2>/dev/null; do :; done\n"
            + "}\n"
            + "stop_wifi() {\n"
            + "  fw_down\n"
            + "  if [ -f \"$PIDF\" ]; then kill $(cat \"$PIDF\") 2>/dev/null; rm -f \"$PIDF\"; fi\n"
            + "  ip addr flush dev wlan1 2>/dev/null\n"
            + "  ip link set wlan1 down 2>/dev/null\n"
            + "  rm -f \"$CONF\"; rm -rf \"$CTRL\"\n"
            + "}\n"
            + "case \"$1\" in\n"
            + "connect)\n"
            + "  if [ -f \"$PIDF\" ] && kill -0 $(cat \"$PIDF\") 2>/dev/null; then\n"
            + "    st=$($WCLI status 2>/dev/null | awk -F= '/^wpa_state=/{print $2}')\n"
            + "    if [ \"$st\" = COMPLETED ]; then\n"
            + "      ip addr add 193.168.0.200/24 dev wlan1 2>/dev/null\n"
            + "      ip route replace 193.168.0.0/24 dev wlan1 2>/dev/null\n"
            + "      fw_up\n"
            + "      echo \"CONNECTED already\"; exit 0\n"
            + "    fi\n"
            + "    kill $(cat \"$PIDF\") 2>/dev/null; sleep 1\n"
            + "  fi\n"
            + "  attempt=1; st=DISCONNECTED\n"
            + "  while [ $attempt -le 2 ]; do\n"
            + "    if [ -f \"$PIDF\" ]; then kill $(cat \"$PIDF\") 2>/dev/null; rm -f \"$PIDF\"; fi\n"
            + "    ip addr flush dev wlan1 2>/dev/null\n"
            + "    ip link set wlan1 up\n"
            + "    cat > \"$CONF\" <<EOF\n"
            + "ctrl_interface=/tmp/dvr_ctrl\n"
            + "ap_scan=1\n"
            + "network={\n"
            + "    ssid=\"__SSID_WPA__\"\n"
            + "    psk=\"__PASS_WPA__\"\n"
            + "    scan_ssid=1\n"
            + "}\n"
            + "EOF\n"
            + "    rm -rf \"$CTRL\"\n"
            + "    nohup /usr/sbin/wpa_supplicant -iwlan1 -Dnl80211 -c \"$CONF\" -dd > \"$LOG\" 2>&1 < /dev/null &\n"
            + "    echo $! > \"$PIDF\"\n"
            + "    i=0; st=DISCONNECTED\n"
            + "    while [ $i -lt 18 ]; do\n"
            + "      sleep 1\n"
            + "      st=$($WCLI status 2>/dev/null | awk -F= '/^wpa_state=/{print $2}')\n"
            + "      [ \"$st\" = COMPLETED ] && break\n"
            + "      i=$((i+1))\n"
            + "    done\n"
            + "    [ \"$st\" = COMPLETED ] && break\n"
            + "    kill $(cat \"$PIDF\") 2>/dev/null; rm -f \"$PIDF\"\n"
            + "    attempt=$((attempt+1)); sleep 1\n"
            + "  done\n"
            + "  if [ \"$st\" = COMPLETED ]; then\n"
            + "    ip addr add 193.168.0.200/24 dev wlan1 2>/dev/null\n"
            + "    ip route replace 193.168.0.0/24 dev wlan1 2>/dev/null\n"
            + "    fw_up\n"
            + "    echo \"CONNECTED state=$st ip=193.168.0.200\"; exit 0\n"
            + "  fi\n"
            + "  echo \"FAILED state=$st\"\n"
            + "  kill $(cat \"$PIDF\") 2>/dev/null; rm -f \"$PIDF\"\n"
            + "  ip link set wlan1 down 2>/dev/null\n"
            + "  exit 2\n"
            + "  ;;\n"
            + "disconnect|stop)\n"
            + "  stop_wifi; echo \"DISCONNECTED\"; exit 0 ;;\n"
            + "status)\n"
            + "  st=$($WCLI status 2>/dev/null | awk -F= '/^wpa_state=/{print $2}')\n"
            + "  echo \"STATE=${st:-DOWN}\"; exit 0 ;;\n"
            + "esac\n";

    /** RTSP 实时流：车机 gst-launch 用 OMX 硬解 + videorate 抽帧，raw RGBA 通过 stdout 交给 HMI 绘制。 */
    static final class LiveStreamImpl implements DvrAdapter.LiveStream {
        static final String URL = "rtsp://" + HOST + ":554/liveRTSP/av4";
        static final int WIDTH = 424;
        static final int HEIGHT = 240;
        static final int FPS = 6;
        

        private volatile boolean running;
        private Process process;
        private Thread reader;

        public synchronized boolean start(final DvrAdapter.LiveStream.Sink sink) {
            stop();
            running = true;
            try {
                final int bytes = WIDTH * HEIGHT * 4;
                ProcessBuilder pb = new ProcessBuilder(
                        "/usr/bin/gst-launch-1.0", "-q",
                        "rtspsrc", "location=" + URL, "protocols=tcp", "latency=120", "drop-on-latency=true", "!",
                        "rtph264depay", "!", "h264parse", "!", "omxh264dec", "!",
                        "videoconvert", "!", "videoscale", "!",
                        "video/x-raw,format=RGBA,width=" + WIDTH + ",height=" + HEIGHT, "!",
                        "videorate", "!", "video/x-raw,framerate=" + FPS + "/1", "!",
                        "fdsink", "fd=1");
                pb.redirectError(new File("/tmp/dvr_live_gst.log"));
                process = pb.start();
                final InputStream in = process.getInputStream();
                reader = new Thread(() -> {
                    DvrAgent.log("LIVE_GST_START " + URL);
                    byte[] a = new byte[bytes], b = new byte[bytes];
                    byte[] cur = a;
                    int count = 0;
                    try {
                        while (running) {
                            int off = 0;
                            while (off < bytes) {
                                int n = in.read(cur, off, bytes - off);
                                if (n < 0) throw new java.io.EOFException("gst stream ended");
                                off += n;
                            }
                            count++;
                            if (count == 1) DvrAgent.log("LIVE_GST_FIRST_FRAME bytes=" + bytes);
                            try { sink.onFrame(cur, WIDTH, HEIGHT); } catch (Throwable ignored) {}
                            cur = (cur == a) ? b : a;
                        }
                    } catch (Throwable error) {
                        if (running) DvrAgent.log("LIVE_GST_ERR frames=" + count + " " + error);
                    }
                    DvrAgent.log("LIVE_GST_END frames=" + count);
                }, "DvrLiveReader");
                reader.setDaemon(true);
                reader.start();
                return true;
            } catch (Throwable error) {
                running = false;
                DvrAgent.log("LIVE_GST_START_ERR " + error);
                return false;
            }
        }

        public synchronized void stop() {
            boolean was = running || process != null;
            running = false;
            Process p = process;
            process = null;
            if (p != null) {
                try { p.destroy(); } catch (Throwable ignored) {}
            }
            if (was) DvrAgent.log("LIVE_GST_STOP");
        }

        public boolean isRunning() { return running && process != null; }
        public int width() { return WIDTH; }
        public int height() { return HEIGHT; }
    }

    DdpaiClient() {
        String cfgSsid = SSID;
        String cfgPass = "CHANGE_ME";
        try {
            File cfg = new File(CONFIG_PATH);
            if (cfg.isFile()) {
                for (String line : Files.readAllLines(cfg.toPath(), StandardCharsets.UTF_8)) {
                    line = line.trim();
                    if (line.startsWith("ssid=")) {
                        String v = line.substring(5).trim();
                        if (v.length() > 0) cfgSsid = v;
                    } else if (line.startsWith("pass=")) {
                        String v = line.substring(5).trim();
                        if (v.length() > 0) cfgPass = v;
                    }
                }
            }
        } catch (Throwable ignored) {}
        this.ssid = cfgSsid;
        this.pass = cfgPass;
    }

    private static String shellQuote(String s) {
        return (s == null ? "" : s).replace("'", "'\\''");
    }

    private static String wpaEscape(String s) {
        return (s == null ? "" : s).replace("\\", "\\\\").replace("\"", "\\\"");
    }

    public String wifiConnect() {
        return runWifiScript("connect", 50000);
    }

    public String wifiDisconnect() {
        return runWifiScript("disconnect", 10000);
    }

    private String runWifiScript(String arg, int timeoutMs) {
        try {
            String script = WIFI_SCRIPT
                    .replace("__SSID_SQ__", shellQuote(ssid))
                    .replace("__PASS_SQ__", shellQuote(pass))
                    .replace("__SSID_WPA__", wpaEscape(ssid))
                    .replace("__PASS_WPA__", wpaEscape(pass));
            Files.write(Paths.get(WIFI_SCRIPT_PATH), script.getBytes(StandardCharsets.UTF_8));
            ProcessBuilder pb = new ProcessBuilder("sh", WIFI_SCRIPT_PATH, arg);
            pb.redirectErrorStream(true);
            Process p = pb.start();
            final StringBuilder out = new StringBuilder();
            Thread reader = new Thread(() -> {
                try (BufferedReader br = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = br.readLine()) != null) out.append(line).append('\n');
                } catch (Exception ignored) {}
            }, "DvrWifiReader");
            reader.setDaemon(true);
            reader.start();
            if (!p.waitFor(timeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS)) {
                p.destroy();
                return "TIMEOUT " + out.toString().trim();
            }
            reader.join(1000);
            return out.toString().trim();
        } catch (Throwable error) {
            return "ERROR " + error;
        }
    }

    public DvrAdapter.Info fetchInfo() throws Exception {
        String resp = http("GET", "http://" + HOST + "/vcam/cmd.cgi?cmd=API_GetBaseInfo", null, null);
        DvrAgent.log("CAM_HTTP_INFO " + abbreviate(resp, 240));
        String data = extractDataString(resp);
        if (data == null) throw new IllegalStateException("bad base info response");
        DvrAdapter.Info info = new DvrAdapter.Info();
        String m = field(data, "model");
        String v = field(data, "version");
        if (m != null && m.length() > 0) info.model = m;
        if (v != null) info.version = v;
        String n = field(data, "nickname");
        if (n != null) info.nickname = n;
        info.capacityKb = longField(data, "sdcapacity");
        info.spareKb = longField(data, "sdspare");
        return info;
    }

    public DvrAdapter.Lists fetchLists() throws Exception {
        DvrAdapter.Lists lists = new DvrAdapter.Lists();
        String sid = requestSessionId();
        if (sid == null) throw new IllegalStateException("no session id");
        String playBody = "{\"page\":0,\"count\":80,\"property\":\"Normal\",\"format\":\"all\",\"backward\":0,\"from\":0}";
        String normalResp = http("POST", "http://" + HOST + "/vcam/cmd.cgi?cmd=APP_PlaybackListReq", sid, playBody);
        DvrAgent.log("CAM_HTTP_NORMAL " + abbreviate(normalResp, 200));
        String normalData = extractDataString(normalResp);
        if (normalData != null) {
            lists.normal = uniqueMatches(normalData, "\"name\"\\s*:\\s*\"([^\"]+)\"", 80);
            Matcher mi = Pattern.compile("\"index\"\\s*:\\s*\"(\\d+)\"[^}]*?\"name\"\\s*:\\s*\"([^\"]+)\"").matcher(normalData);
            while (mi.find()) lists.idxByName.put(mi.group(2), mi.group(1));
        }

        String eventBody = "{\"page\":0,\"count\":40}";
        String eventResp = http("POST", "http://" + HOST + "/vcam/cmd.cgi?cmd=APP_EventListReq", sid, eventBody);
        DvrAgent.log("CAM_HTTP_EVENT " + abbreviate(eventResp, 200));
        String eventData = extractDataString(eventResp);
        if (eventData != null) {
            lists.event = uniqueMatches(eventData, "\"bvideoname\"\\s*:\\s*\"([^\"]+)\"", 40);
            lists.photo = uniqueMatches(eventData, "\"imgname\"\\s*:\\s*\"([^\"]+)\"", 40);
            Matcher mi = Pattern.compile("\"index\"\\s*:\\s*\"(\\d+)\"[^}]*?\"(?:bvideoname|imgname)\"\\s*:\\s*\"([^\"]+)\"").matcher(eventData);
            while (mi.find()) lists.idxByName.put(mi.group(2), mi.group(1));
        }
        return lists;
    }

    public DvrAdapter.SettingsSchema fetchSettings() throws Exception {
        String body = "{\"keys\":["
                + "{\"key\":\"mic_switch\"},{\"key\":\"osd_switch\"},"
                + "{\"key\":\"record_resolution\"},{\"key\":\"image_quality\"},"
                + "{\"key\":\"gsensor_mode_100level\"},{\"key\":\"gsensor_mode_parking_100level\"}"
                + "]}";
        String resp = postJson("API_GeneralQuery", body);
        String data = extractDataString(resp);
        if (data == null) throw new IllegalStateException("bad settings response");
        DvrAgent.log("CAM_HTTP_SETTINGS " + abbreviate(data, 260));

        boolean micOn = true, osdOn = true;
        String recordResolution = "1620P_1440P_1080P", imageQuality = "low";
        int gsensor = 25, parkGsensor = 50;
        Matcher ms = Pattern.compile("\"key\"\\s*:\\s*\"([^\"]+)\"\\s*,\\s*\"value\"\\s*:\\s*\"([^\"]*)\"").matcher(data);
        while (ms.find()) {
            String k = ms.group(1), v = ms.group(2);
            if ("mic_switch".equals(k)) micOn = "on".equalsIgnoreCase(v);
            else if ("osd_switch".equals(k)) osdOn = "on".equalsIgnoreCase(v);
            else if ("image_quality".equals(k) && v.length() > 0) imageQuality = v;
            else if ("record_resolution".equals(k) && v.length() > 0) recordResolution = v;
        }
        Matcher mi = Pattern.compile("\"key\"\\s*:\\s*\"([^\"]+)\"\\s*,\\s*\"value\"\\s*:\\s*(\\d+)").matcher(data);
        while (mi.find()) {
            String k = mi.group(1);
            int v;
            try { v = Integer.parseInt(mi.group(2)); } catch (Exception e) { continue; }
            if ("gsensor_mode_100level".equals(k)) gsensor = v;
            else if ("gsensor_mode_parking_100level".equals(k)) parkGsensor = v;
        }

        DvrAdapter.SettingsSchema schema = new DvrAdapter.SettingsSchema();
        schema.items.add(new DvrAdapter.SettingItem("mic_switch", "录制声音", "toggle",
                micOn ? "on" : "off", "是否录制车内声音", null));
        schema.items.add(new DvrAdapter.SettingItem("osd_switch", "录像水印", "toggle",
                osdOn ? "on" : "off", "在画面中叠加时间/速度水印", null));

        java.util.List<DvrAdapter.Option> resOpts = new java.util.ArrayList<DvrAdapter.Option>();
        String[] parts = (recordResolution == null ? "" : recordResolution).split("_");
        for (int i = 0; i < parts.length && i < 3; i++) {
            String p = parts[i].trim();
            if (p.length() == 0) continue;
            String q = i == 0 ? "high" : (i == 1 ? "middle" : "low");
            resOpts.add(new DvrAdapter.Option(p.toLowerCase(), q));
        }
        if (resOpts.isEmpty()) {
            resOpts.add(new DvrAdapter.Option("1620p", "high"));
            resOpts.add(new DvrAdapter.Option("1440p", "middle"));
            resOpts.add(new DvrAdapter.Option("1080p", "low"));
        }
        String quality = "high".equalsIgnoreCase(imageQuality) ? "high"
                : ("middle".equalsIgnoreCase(imageQuality) ? "middle" : "low");
        schema.items.add(new DvrAdapter.SettingItem("resolution", "录像分辨率", "choice",
                quality, "选择录像清晰度", resOpts));

        java.util.List<DvrAdapter.Option> sensOpts = new java.util.ArrayList<DvrAdapter.Option>();
        sensOpts.add(new DvrAdapter.Option("低", "25"));
        sensOpts.add(new DvrAdapter.Option("中", "50"));
        sensOpts.add(new DvrAdapter.Option("高", "75"));
        String sens = gsensor <= 30 ? "25" : (gsensor <= 60 ? "50" : "75");
        String park = parkGsensor <= 30 ? "25" : (parkGsensor <= 60 ? "50" : "75");
        schema.items.add(new DvrAdapter.SettingItem("gsensor_mode_100level", "紧急录像灵敏度", "choice",
                sens, "发生碰撞时自动紧急录像的灵敏度", sensOpts));
        schema.items.add(new DvrAdapter.SettingItem("gsensor_mode_parking_100level", "停车监控灵敏度", "choice",
                park, "停车监控灵敏度", sensOpts));
        return schema;
    }

    public boolean saveSetting(String key, String value) {
        if ("mic_switch".equals(key) || "osd_switch".equals(key)) return saveString(key, value);
        if ("resolution".equals(key)) return saveString("image_quality", value);
        if ("gsensor_mode_100level".equals(key) || "gsensor_mode_parking_100level".equals(key)) {
            try { return saveInt(key, Integer.parseInt(value)); } catch (Exception e) { return false; }
        }
        return false;
    }

    public String brandName() { return "DDPAI"; }
    public String defaultModel() { return "DDPAI MINI3S"; }
    public String ssidText() { return ssid; }
    public DvrAdapter.LiveStream createLiveStream() { return new LiveStreamImpl(); }
    public DvrAdapter.FilePlayer createFilePlayer() { return new FilePlayerImpl(); }
    public int liveWidth() { return LiveStreamImpl.WIDTH; }
    public int liveHeight() { return LiveStreamImpl.HEIGHT; }
    public int fileWidth() { return FilePlayerImpl.WIDTH; }
    public int fileHeight() { return FilePlayerImpl.HEIGHT; }
    public int fileFps() { return FilePlayerImpl.FPS; }

    private boolean saveString(String key, String value) {
        try {
            String body = "{\"string_params\":[{\"key\":\"" + key + "\",\"value\":\"" + value + "\"}]}";
            String resp = postJson("API_GeneralSave", body);
            boolean ok = isOk(resp);
            DvrAgent.log("CAM_SET_STR " + key + "=" + value + " ok=" + ok + " resp=" + abbreviate(resp, 120));
            return ok;
        } catch (Throwable error) {
            DvrAgent.log("CAM_SET_STR_ERR " + key + " " + error);
            return false;
        }
    }

    private boolean saveInt(String key, int value) {
        try {
            String body = "{\"int_params\":[{\"key\":\"" + key + "\",\"value\":" + value + "}]}";
            String resp = postJson("API_GeneralSave", body);
            boolean ok = isOk(resp);
            DvrAgent.log("CAM_SET_INT " + key + "=" + value + " ok=" + ok + " resp=" + abbreviate(resp, 120));
            return ok;
        } catch (Throwable error) {
            DvrAgent.log("CAM_SET_INT_ERR " + key + " " + error);
            return false;
        }
    }

    /** 把当前实时预览帧保存为 JPEG（App 的“拍照”本质就是截取预览画面，MINI3S 没有可用的真机拍照 CGI）。 */
    public String saveFrameJpeg(byte[] rgba, int w, int h) throws Exception {
        if (rgba == null || rgba.length < w * h * 4) throw new IllegalArgumentException("no frame");
        final String dir = "/data/dvr-panel-agent/photos";
        File d = new File(dir);
        if (!d.exists() && !d.mkdirs()) throw new IllegalStateException("mkdir failed");
        String name = "DVR_" + new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date()) + ".jpg";
        File out = new File(d, name);
        int[] pix = new int[w * h];
        for (int i = 0, p = 0; i < pix.length; i++, p += 4) {
            int r = rgba[p] & 255, g = rgba[p + 1] & 255, b = rgba[p + 2] & 255;
            pix[i] = (r << 16) | (g << 8) | b;
        }
        java.awt.image.BufferedImage img = new java.awt.image.BufferedImage(w, h, java.awt.image.BufferedImage.TYPE_INT_RGB);
        img.setRGB(0, 0, w, h, pix, 0, w);
        if (!javax.imageio.ImageIO.write(img, "jpg", out))
            throw new IllegalStateException("jpeg writer unavailable");
        DvrAgent.log("DVR_SNAP_SAVED " + out.getAbsolutePath() + " bytes=" + out.length());
        return out.getAbsolutePath();
    }

    /** 文件回放：通过记录仪 HTTP 边下边播 mp4，gst 解复用/解码后按 6fps 输出 640x360 RGBA 帧。 */
    static final class FilePlayerImpl implements DvrAdapter.FilePlayer {
        static final int WIDTH = 640;
        static final int HEIGHT = 360;
        static final int FPS = 6;
        

        private volatile boolean running;
        private volatile boolean paused;
        private Process process;
        private String pidFile;
        private Thread reader;

        static String urlFor(String name) {
            try {
                String enc = java.net.URLEncoder.encode(name == null ? "" : name, "UTF-8").replace("+", "%20");
                return "http://" + HOST + "/" + enc;
            } catch (Throwable error) {
                return "http://" + HOST + "/" + name;
            }
        }

        public synchronized boolean start(String name, final DvrAdapter.FilePlayer.Sink sink) {
            stop();
            running = true;
            paused = false;
            try {
                final int bytes = WIDTH * HEIGHT * 4;
                final String url = urlFor(name);
                pidFile = "/tmp/dvr_play_" + System.nanoTime() + ".pid";
                String cmd = "echo $$ > " + pidFile + "; exec /usr/bin/gst-launch-1.0 -q "
                        + "souphttpsrc location='" + url + "' ! qtdemux ! decodebin ! "
                        + "videoconvert ! videoscale ! "
                        + "video/x-raw,format=RGBA,width=" + WIDTH + ",height=" + HEIGHT + " ! "
                        + "videorate ! video/x-raw,framerate=" + FPS + "/1 ! fdsink fd=1";
                ProcessBuilder pb = new ProcessBuilder("/bin/sh", "-c", cmd);
                pb.redirectError(new File("/tmp/dvr_play_gst.log"));
                process = pb.start();
                final InputStream in = process.getInputStream();
                reader = new Thread(() -> {
                    DvrAgent.log("PLAY_GST_START " + url);
                    byte[] a = new byte[bytes], b = new byte[bytes];
                    byte[] cur = a;
                    int count = 0;
                    try {
                        while (running) {
                            int off = 0;
                            while (off < bytes) {
                                int n = in.read(cur, off, bytes - off);
                                if (n < 0) throw new java.io.EOFException("gst play ended");
                                off += n;
                            }
                            count++;
                            if (count == 1) DvrAgent.log("PLAY_GST_FIRST_FRAME bytes=" + bytes);
                            try { sink.onFrame(cur, WIDTH, HEIGHT); } catch (Throwable ignored) {}
                            cur = (cur == a) ? b : a;
                        }
                    } catch (Throwable error) {
                        if (running) DvrAgent.log("PLAY_GST_ERR frames=" + count + " " + error);
                    }
                    DvrAgent.log("PLAY_GST_END frames=" + count);
                    boolean naturalEnd = running;
                    if (naturalEnd) {
                        running = false;
                        try { sink.onEnd(); } catch (Throwable ignored) {}
                    }
                    try { in.close(); } catch (Throwable ignored) {}
                }, "DvrPlayReader");
                reader.setDaemon(true);
                reader.start();
                return true;
            } catch (Throwable error) {
                running = false;
                DvrAgent.log("PLAY_GST_START_ERR " + error);
                return false;
            }
        }

        public void setPaused(boolean pause) {
            if (!running || process == null || paused == pause) return;
            paused = pause;
            String pf = pidFile;
            if (pf == null) return;
            try {
                new ProcessBuilder("/bin/sh", "-c", "kill -" + (pause ? "STOP" : "CONT") + " $(cat " + pf + ") 2>/dev/null").start();
                DvrAgent.log("PLAY_GST_" + (pause ? "PAUSE" : "RESUME"));
            } catch (Throwable error) {
                DvrAgent.log("PLAY_GST_PAUSE_ERR " + error);
            }
        }

        public synchronized void stop() {
            boolean was = running || process != null;
            running = false;
            if (paused) {
                paused = false;
                String pf = pidFile;
                if (pf != null) {
                    try { new ProcessBuilder("/bin/sh", "-c", "kill -CONT $(cat " + pf + ") 2>/dev/null").start(); } catch (Throwable ignored) {}
                }
            }
            Process p = process;
            process = null;
            if (p != null) {
                try { p.destroy(); } catch (Throwable ignored) {}
            }
            String pf = pidFile;
            pidFile = null;
            if (pf != null) {
                try { new File(pf).delete(); } catch (Throwable ignored) {}
            }
            if (was) DvrAgent.log("PLAY_GST_STOP");
        }

        public boolean isRunning() { return running && process != null; }
        public boolean isPaused() { return paused; }
        public int width() { return WIDTH; }
        public int height() { return HEIGHT; }
        public int fps() { return FPS; }
    }

    /** 通过 HTTP GET /<文件名> 读取 JPEG 并缩成 HMI 纹理可直接绘制的 RGBA。 */
    public DvrAdapter.Photo fetchPhoto(String name, int maxW, int maxH) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(FilePlayerImpl.urlFor(name)).openConnection();
        conn.setConnectTimeout(5000);
        conn.setReadTimeout(15000);
        conn.setRequestMethod("GET");
        int code = conn.getResponseCode();
        if (code < 200 || code >= 300) throw new IllegalStateException("HTTP " + code);
        byte[] data;
        try (InputStream in = conn.getInputStream(); java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream()) {
            byte[] buf = new byte[16384];
            int n, total = 0;
            while ((n = in.read(buf)) > 0) {
                total += n;
                if (total > 30 * 1024 * 1024) throw new IllegalStateException("photo too large");
                out.write(buf, 0, n);
            }
            data = out.toByteArray();
        }
        conn.disconnect();
        DvrAgent.log("CAM_PHOTO_GET " + name + " bytes=" + data.length);
        java.awt.image.BufferedImage src = javax.imageio.ImageIO.read(new java.io.ByteArrayInputStream(data));
        if (src == null) throw new IllegalStateException("bad jpeg");
        int sw = src.getWidth(), sh = src.getHeight();
        double scale = Math.min(1.0, Math.min(maxW / (double) sw, maxH / (double) sh));
        int dw = Math.max(1, (int) Math.round(sw * scale));
        int dh = Math.max(1, (int) Math.round(sh * scale));
        int[] row = new int[sw];
        byte[] rgba = new byte[dw * dh * 4];
        for (int dy = 0; dy < dh; dy++) {
            int sy = Math.min(sh - 1, (int) ((long) dy * sh / dh));
            src.getRGB(0, sy, sw, 1, row, 0, sw);
            int p = dy * dw * 4;
            for (int dx = 0; dx < dw; dx++, p += 4) {
                int sx = Math.min(sw - 1, (int) ((long) dx * sw / dw));
                int c = row[sx];
                rgba[p] = (byte) ((c >> 16) & 255);
                rgba[p + 1] = (byte) ((c >> 8) & 255);
                rgba[p + 2] = (byte) (c & 255);
                rgba[p + 3] = (byte) 255;
            }
        }
        DvrAdapter.Photo photo = new DvrAdapter.Photo();
        photo.rgba = rgba;
        photo.width = dw;
        photo.height = dh;
        return photo;
    }

    /** 尝试通过 APP_DeleteEvent 删除记录仪文件；不同固件参数格式不一致，逐个尝试常见格式。 */
    public boolean deleteEvent(String index, String name) throws Exception {
        String sid = requestSessionId();
        if (sid == null) throw new IllegalStateException("no session id");
        String safe = name == null ? "" : name.replace("\\", "").replace("\"", "");
        String idx = index == null ? "" : index;
        String[] bodies;
        if (idx.length() > 0) {
            bodies = new String[] {
                    "{\"index\":\"" + idx + "\",\"name\":\"" + safe + "\"}",
                    "{\"index\":\"" + idx + "\",\"type\":1}",
                    "{\"index\":\"" + idx + "\"}"
            };
        } else {
            bodies = new String[] {
                    "{\"name\":\"" + safe + "\"}",
                    "{\"filename\":\"" + safe + "\"}"
            };
        }
        String last = "";
        for (String body : bodies) {
            String resp = http("POST", "http://" + HOST + "/vcam/cmd.cgi?cmd=APP_DeleteEvent", sid, body);
            last = abbreviate(resp, 180);
            DvrAgent.log("CAM_DELETE " + body + " -> " + last);
            if (isOk(resp)) return true;
        }
        throw new IllegalStateException("记录仪拒绝删除 " + last);
    }

    /** 拍照：APP 拍照按钮。部分老固件会返回 0x77000045，界面会提示失败原因。 */
    public boolean snapshot() {
        try {
            String resp = postJson("API_CameraCapture", "");
            DvrAgent.log("CAM_SNAPSHOT " + abbreviate(resp, 140));
            return isOk(resp);
        } catch (Throwable error) {
            DvrAgent.log("CAM_SNAPSHOT_ERR " + error);
            return false;
        }
    }

    public void setAppLive(boolean on) {
        try {
            postJson("API_SetAppLiveState", "{\"switch\":\"" + (on ? "on" : "off") + "\"}");
        } catch (Throwable ignored) {}
    }

    private static boolean isOk(String resp) {
        if (resp == null) return false;
        Matcher m = Pattern.compile("\"errcode\"\\s*:\\s*(-?\\d+)").matcher(resp);
        return m.find() && "0".equals(m.group(1));
    }

    private static String postJson(String cmd, String body) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL("http://" + HOST + "/vcam/cmd.cgi?cmd=" + cmd).openConnection();
        conn.setConnectTimeout(4000);
        conn.setReadTimeout(6000);
        conn.setRequestMethod("POST");
        conn.setUseCaches(false);
        conn.setRequestProperty("Accept-Encoding", "identity");
        conn.setRequestProperty("Content-Type", "application/json");
        byte[] bytes = (body == null ? "" : body).getBytes(StandardCharsets.UTF_8);
        conn.setDoOutput(true);
        conn.setFixedLengthStreamingMode(bytes.length);
        try (OutputStream os = conn.getOutputStream()) { os.write(bytes); }
        int code = conn.getResponseCode();
        InputStream is = code >= 400 ? conn.getErrorStream() : conn.getInputStream();
        StringBuilder sb = new StringBuilder();
        if (is != null) {
            try (BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
                String line;
                while ((line = br.readLine()) != null) sb.append(line);
            }
        }
        conn.disconnect();
        if (code >= 400) throw new IllegalStateException("HTTP " + code);
        return sb.toString();
    }

    private static String requestSessionId() throws Exception {
        String resp = http("GET", "http://" + HOST + "/vcam/cmd.cgi?cmd=API_RequestSessionID", null, null);
        String data = extractDataString(resp);
        if (data == null) return null;
        return field(data, "acSessionId");
    }

    private static String http(String method, String urlStr, String sessionId, String body) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
        conn.setConnectTimeout(5000);
        conn.setReadTimeout(8000);
        conn.setRequestMethod(method);
        conn.setUseCaches(false);
        conn.setRequestProperty("Accept-Encoding", "identity");
        if (sessionId != null) {
            conn.setRequestProperty("sessionid", sessionId);
            conn.setRequestProperty("Cookie", "SessionID=" + sessionId);
            conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
        }
        if ("POST".equals(method)) {
            conn.setDoOutput(true);
            byte[] bytes = (body == null ? "" : body).getBytes(StandardCharsets.UTF_8);
            conn.setFixedLengthStreamingMode(bytes.length);
            try (OutputStream os = conn.getOutputStream()) {
                os.write(bytes);
            }
        }
        int code = conn.getResponseCode();
        InputStream is = code >= 400 ? conn.getErrorStream() : conn.getInputStream();
        StringBuilder sb = new StringBuilder();
        if (is != null) {
            try (BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
                String line;
                while ((line = br.readLine()) != null) sb.append(line);
            }
        }
        conn.disconnect();
        if (code >= 400) throw new IllegalStateException("HTTP " + code);
        return sb.toString();
    }

    private static String extractDataString(String resp) {
        if (resp == null) return null;
        int i = resp.indexOf("\"data\":\"");
        if (i < 0) return null;
        i += 8;
        StringBuilder sb = new StringBuilder();
        while (i < resp.length()) {
            char c = resp.charAt(i++);
            if (c == '"') break;
            if (c == '\\' && i < resp.length()) {
                char e = resp.charAt(i++);
                switch (e) {
                    case 'n': sb.append('\n'); break;
                    case 'r': sb.append('\r'); break;
                    case 't': sb.append('\t'); break;
                    case 'b': sb.append('\b'); break;
                    case 'f': sb.append('\f'); break;
                    case '"': sb.append('"'); break;
                    case '\\': sb.append('\\'); break;
                    case '/': sb.append('/'); break;
                    case 'u':
                        if (i + 4 <= resp.length()) {
                            try { sb.append((char) Integer.parseInt(resp.substring(i, i + 4), 16)); i += 4; }
                            catch (Exception ignored) {}
                        }
                        break;
                    default: sb.append(e);
                }
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    private static String field(String json, String key) {
        Matcher m = Pattern.compile("\"" + Pattern.quote(key) + "\"\\s*:\\s*\"((?:\\\\.|[^\"\\\\])*)\"").matcher(json);
        if (!m.find()) return null;
        return m.group(1).replace("\\\"", "\"").replace("\\\\", "\\");
    }

    private static long longField(String json, String key) {
        Matcher m = Pattern.compile("\"" + Pattern.quote(key) + "\"\\s*:\\s*(\\d+)").matcher(json);
        return m.find() ? Long.parseLong(m.group(1)) : 0L;
    }

    private static String[] uniqueMatches(String text, String regex, int cap) {
        Set<String> set = new LinkedHashSet<>();
        Matcher m = Pattern.compile(regex).matcher(text);
        while (m.find() && set.size() < cap) {
            String v = m.group(1);
            if (v != null && v.length() > 0) set.add(v);
        }
        List<String> list = new ArrayList<>(set);
        return list.toArray(new String[0]);
    }

    private static String abbreviate(String s, int max) {
        if (s == null) return "null";
        return s.length() <= max ? s : s.substring(0, max) + "…";
    }
}


