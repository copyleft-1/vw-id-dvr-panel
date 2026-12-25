package dvr35;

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
            + "HINT=/data/dvr-panel-agent/dvr_wpa_hint\n"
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
            + "    kill $(cat \"$PIDF\") 2>/dev/null; sleep 0.2\n"
            + "  fi\n"
            + "  HBSSID=''; HFREQ=''\n"
            + "  if [ -f \"$HINT\" ]; then . \"$HINT\" 2>/dev/null; HBSSID=\"$hint_bssid\"; HFREQ=\"$hint_freq\"; fi\n"
            + "  st=DISCONNECTED\n"
            + "  if [ -n \"$HBSSID\" ] && [ -n \"$HFREQ\" ]; then\n"
            + "    ip addr flush dev wlan1 2>/dev/null\n"
            + "    ip link set wlan1 up\n"
            + "    /usr/sbin/iw dev wlan1 set power_save off 2>/dev/null\n"
            + "    sleep 0.15\n"
            + "    cat > \"$CONF\" <<EOF\n"
            + "ctrl_interface=/tmp/dvr_ctrl\n"
            + "ap_scan=1\n"
            + "network={\n"
            + "    ssid=\"__SSID_WPA__\"\n"
            + "    psk=\"__PASS_WPA__\"\n"
            + "    bssid=$HBSSID\n"
            + "    scan_freq=$HFREQ\n"
            + "    scan_ssid=1\n"
            + "}\n"
            + "EOF\n"
            + "    rm -rf \"$CTRL\"\n"
            + "    nohup /usr/sbin/wpa_supplicant -iwlan1 -Dnl80211 -c \"$CONF\" > \"$LOG\" 2>&1 < /dev/null &\n"
            + "    echo $! > \"$PIDF\"\n"
            + "    i=0\n"
            + "    while [ $i -lt 14 ]; do\n"
            + "      sleep 0.1\n"
            + "      st=$($WCLI status 2>/dev/null | awk -F= '/^wpa_state=/{print $2}')\n"
            + "      [ \"$st\" = COMPLETED ] && break\n"
            + "      i=$((i+1))\n"
            + "    done\n"
            + "    if [ \"$st\" != COMPLETED ]; then kill $(cat \"$PIDF\") 2>/dev/null; rm -f \"$PIDF\"; sleep 0.2; fi\n"
            + "  fi\n"
            + "  attempt=1\n"
            + "  while [ \"$st\" != COMPLETED ] && [ $attempt -le 2 ]; do\n"
            + "    if [ -f \"$PIDF\" ]; then kill $(cat \"$PIDF\") 2>/dev/null; rm -f \"$PIDF\"; fi\n"
            + "    ip addr flush dev wlan1 2>/dev/null\n"
            + "    ip link set wlan1 up\n"
            + "    /usr/sbin/iw dev wlan1 set power_save off 2>/dev/null\n"
            + "    sleep 0.15\n"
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
            + "    nohup /usr/sbin/wpa_supplicant -iwlan1 -Dnl80211 -c \"$CONF\" > \"$LOG\" 2>&1 < /dev/null &\n"
            + "    echo $! > \"$PIDF\"\n"
            + "    i=0\n"
            + "    while [ $i -lt 34 ]; do\n"
            + "      sleep 0.15\n"
            + "      st=$($WCLI status 2>/dev/null | awk -F= '/^wpa_state=/{print $2}')\n"
            + "      [ \"$st\" = COMPLETED ] && break\n"
            + "      i=$((i+1))\n"
            + "    done\n"
            + "    [ \"$st\" = COMPLETED ] && break\n"
            + "    kill $(cat \"$PIDF\") 2>/dev/null; rm -f \"$PIDF\"\n"
            + "    attempt=$((attempt+1)); sleep 0.2\n"
            + "  done\n"
            + "  if [ \"$st\" = COMPLETED ]; then\n"
            + "    ip addr add 193.168.0.200/24 dev wlan1 2>/dev/null\n"
            + "    ip route replace 193.168.0.0/24 dev wlan1 2>/dev/null\n"
            + "    fw_up\n"
            + "    hb=$($WCLI status 2>/dev/null | awk -F= '/^bssid=/{print $2}')\n"
            + "    hf=$($WCLI status 2>/dev/null | awk -F= '/^freq=/{print $2}')\n"
            + "    if [ -n \"$hb\" ] && [ -n \"$hf\" ]; then printf \"hint_bssid=%s\\nhint_freq=%s\\n\" \"$hb\" \"$hf\" > \"$HINT\"; fi\n"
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

    private static void terminate(Process p) {
        if (p == null) return;
        try { p.destroy(); } catch (Throwable ignored) {}
        try {
            if (!p.waitFor(300, java.util.concurrent.TimeUnit.MILLISECONDS)) {
                try { p.destroyForcibly(); } catch (Throwable ignored) {}
                try { p.waitFor(300, java.util.concurrent.TimeUnit.MILLISECONDS); } catch (Throwable ignored) {}
            }
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            try { p.destroyForcibly(); } catch (Throwable ignored) {}
        }
    }

    private static void runShellQuiet(String cmd) {
        try {
            Process p = new ProcessBuilder("/bin/sh", "-c", cmd).start();
            terminate(p);
        } catch (Throwable ignored) {}
    }

    /** RTSP 实时流：OMX 硬解直出 BGRx，硬件缩放到 1152x648 后再转 RGBA，30fps 低延迟进 HMI。 */
    static final class LiveStreamImpl implements DvrAdapter.LiveStream {
        static final String URL = "rtsp://" + HOST + ":554/liveRTSP/av4";
        static final int WIDTH = 1152;
        static final int HEIGHT = 648;
        static final int FPS = 30;

        private volatile boolean running;
        private int generation;
        private Process process;
        private volatile InputStream readerIn;
        private Thread reader;

        public synchronized boolean start(final DvrAdapter.LiveStream.Sink sink) {
            stop();
            final int myGen = ++generation;
            running = true;
            try {
                final int bytes = WIDTH * HEIGHT * 4;
                ProcessBuilder pb = new ProcessBuilder(
                        "/usr/bin/gst-launch-1.0", "-q",
                        "rtspsrc", "location=" + URL, "protocols=tcp", "latency=200", "!",
                        "rtph264depay", "!", "h264parse", "!", "omxh264dec", "!",
                        "video/x-raw,format=BGRx", "!", "videoscale", "!",
                        "video/x-raw,format=BGRx,width=" + WIDTH + ",height=" + HEIGHT, "!",
                        "videoconvert", "!", "video/x-raw,format=RGBA", "!",
                        "fdsink", "fd=1");
                pb.redirectError(new File("/tmp/dvr_live_gst.log"));
                process = pb.start();
                final InputStream in = process.getInputStream();
                readerIn = in;
                reader = new Thread(() -> {
                    DvrAgent.log("LIVE_GST_START " + URL);
                    byte[][] pool = new byte[][]{new byte[bytes], new byte[bytes], new byte[bytes]};
                    int slot = 0;
                    int count = 0;
                    try {
                        while (running && generation == myGen) {
                            byte[] cur = pool[slot];
                            int off = 0;
                            while (off < bytes) {
                                int n = in.read(cur, off, bytes - off);
                                if (n < 0) throw new java.io.EOFException("gst stream ended");
                                off += n;
                                if (!running || generation != myGen) break;
                            }
                            if (!running || generation != myGen) break;
                            count++;
                            if (count == 1) DvrAgent.log("LIVE_GST_FIRST_FRAME bytes=" + bytes);
                            try { sink.onFrame(cur, WIDTH, HEIGHT); } catch (Throwable ignored) {}
                            slot = (slot + 1) % pool.length;
                        }
                    } catch (Throwable error) {
                        if (running && generation == myGen) DvrAgent.log("LIVE_GST_ERR frames=" + count + " " + error);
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
            generation++;
            running = false;
            Process p = process;
            process = null;
            InputStream in = readerIn;
            readerIn = null;
            try { if (in != null) in.close(); } catch (Throwable ignored) {}
            terminate(p);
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
                terminate(p);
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
        if (m != null && m.length() > 0) {
            String mm = m.trim();
            if (mm.equalsIgnoreCase("DDPAI MINI3S") || mm.equalsIgnoreCase("MINI3S")) mm = "盯盯拍 MINI3S";
            info.model = mm;
        }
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
        // 照片目录：事件列表里的 imgname 不一定包含记录仪抓拍/截图，单独查 Config.cgi 的 photo 目录
        // （盯盯拍 App 的“照片/相册”就是读这个目录，新拍的照片不在这里就说明确实没写到卡上）。
        try {
            String photoDirResp = http("GET", "http://" + HOST
                    + "/cgi-bin/Config.cgi?action=dir&property=photo&format=all&backward=0&count=40&from=0", null, null);
            DvrAgent.log("CAM_HTTP_PHOTODIR " + abbreviate(photoDirResp, 240));
            String[] dirPhotos = parseDirPhotoNames(photoDirResp);
            if (dirPhotos.length > 0) {
                java.util.LinkedHashSet<String> merged = new java.util.LinkedHashSet<>();
                for (String n : dirPhotos) if (n != null && n.length() > 0) merged.add(n);
                if (lists.photo != null) for (String n : lists.photo) if (n != null && n.length() > 0) merged.add(n);
                lists.photo = merged.toArray(new String[0]);
            }
            DvrAgent.log("CAM_PHOTO_COUNT dir=" + dirPhotos.length + " merged=" + (lists.photo == null ? 0 : lists.photo.length));
        } catch (Throwable error) {
            DvrAgent.log("CAM_HTTP_PHOTODIR_ERR " + error);
        }
        return lists;
    }

    /** 解析 Config.cgi?action=dir&property=photo 的 XML：<file ...><name>xxx</name>...</file>。 */
    private static String[] parseDirPhotoNames(String resp) {
        java.util.ArrayList<String> out = new java.util.ArrayList<>();
        if (resp == null) return new String[0];
        String data = extractDataString(resp);
        String xml = data != null ? data : resp;
        Matcher m = Pattern.compile("<name>\\s*([^<]+?)\\s*</name>").matcher(xml);
        while (m.find()) {
            String n = m.group(1).replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">").trim();
            if (n.length() == 0) continue;
            if (!out.contains(n)) out.add(n);
            if (out.size() >= 40) break;
        }
        return out.toArray(new String[0]);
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
    public String defaultModel() { return "盯盯拍 MINI3S"; }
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

    /** 车机本地保存的照片目录（记录仪不支持写卡时的兜底）。 */
    public String[] listLocalPhotos() {
        java.util.ArrayList<String> out = new java.util.ArrayList<>();
        File d = new File("/data/dvr-panel-agent/photos");
        File[] files = d.listFiles();
        if (files != null) {
            java.util.Arrays.sort(files, (a, b) -> b.getName().compareTo(a.getName()));
            for (File f : files) {
                if (f.isFile() && f.getName().toLowerCase(Locale.US).endsWith(".jpg")) out.add(f.getName());
            }
        }
        return out.toArray(new String[0]);
    }

    public DvrAdapter.Photo fetchLocalPhoto(String name, int maxW, int maxH) throws Exception {
        if (name == null || name.contains("/") || name.contains("..")) throw new IllegalArgumentException("bad name");
        File f = new File("/data/dvr-panel-agent/photos", name);
        if (!f.isFile()) throw new IllegalStateException("photo not found");
        if (f.length() > 30L * 1024 * 1024) throw new IllegalStateException("photo too large");
        byte[] data = java.nio.file.Files.readAllBytes(f.toPath());
        DvrAgent.log("LOCAL_PHOTO_GET " + name + " bytes=" + data.length);
        return decodeJpeg(data, maxW, maxH);
    }

    public boolean deleteLocalPhoto(String name) {
        if (name == null || name.contains("/") || name.contains("..")) return false;
        File f = new File("/data/dvr-panel-agent/photos", name);
        boolean ok = f.isFile() && f.delete();
        DvrAgent.log("LOCAL_PHOTO_DELETE " + name + " ok=" + ok);
        return ok;
    }

    /** 文件回放：通过记录仪 HTTP 边下边播 mp4，gst 解复用/解码后按 15fps 输出 640x360 RGBA 帧。 */
    static final class FilePlayerImpl implements DvrAdapter.FilePlayer {
        static final int WIDTH = 1152;
        static final int HEIGHT = 648;
        static final int FPS = 30;
        

        private volatile boolean running;
        private volatile boolean paused;
        private Process process;
        private String pidFile;
        private Thread reader;
        private int generation;

        static String urlFor(String name) {
            try {
                String raw = name == null ? "" : name;
                StringBuilder enc = new StringBuilder();
                String[] parts = raw.split("/", -1);
                for (int i = 0; i < parts.length; i++) {
                    if (i > 0) enc.append('/');
                    enc.append(java.net.URLEncoder.encode(parts[i], "UTF-8").replace("+", "%20"));
                }
                return "http://" + HOST + "/" + enc;
            } catch (Throwable error) {
                return "http://" + HOST + "/" + name;
            }
        }

        public synchronized boolean start(String name, final DvrAdapter.FilePlayer.Sink sink) {
            stop();
            final int myGen = ++generation;
            running = true;
            paused = false;
            final int bytes = WIDTH * HEIGHT * 4;
            final String url = urlFor(name);
            pidFile = "/tmp/dvr_play_" + System.nanoTime() + ".pid";
            final String pf = pidFile;
            reader = new Thread(() -> {
                int total = 0;
                String[] modes = {"h264", "h265", "soft"};
                int modeIndex = 0;
                while (running && generation == myGen) {
                    String mode = modes[Math.min(modeIndex, modes.length - 1)];
                    Process p = null;
                    try {
                        p = launch(url, pf, mode);
                        if (!running || generation != myGen) { terminate(p); break; }
                        process = p;
                        DvrAgent.log("PLAY_GST_START_" + mode + " " + url);
                        byte[] a = new byte[bytes], b = new byte[bytes];
                        byte[] cur = a;
                        int count = 0;
                        long baseNs = 0, rxStartNs = System.nanoTime();
                        int baseCount = 0;
                        InputStream in = p.getInputStream();
                        try {
                            while (running && generation == myGen) {
                                int off = 0;
                                while (off < bytes) {
                                    int n = in.read(cur, off, bytes - off);
                                    if (n < 0) throw new java.io.EOFException("gst play ended");
                                    off += n;
                                    if (!running || generation != myGen) break;
                                }
                                if (!running || generation != myGen) break;
                                count++;
                                long now = System.nanoTime();
                                if (count == 1) {
                                    baseNs = now; baseCount = 1;
                                    DvrAgent.log("PLAY_GST_FIRST_FRAME_" + mode + " bytes=" + bytes + " " + WIDTH + "x" + HEIGHT + "@" + FPS);
                                    rxStartNs = now;
                                } else {
                                    // 硬件解码跑得比实时快，这里按 30fps 节拍交付，并给管道反压，保证速度和清晰度
                                    long due = baseNs + (count - baseCount) * 1_000_000_000L / FPS;
                                    long wait = due - now;
                                    if (wait > 1_000_000L) {
                                        try { Thread.sleep(wait / 1_000_000L, (int) (wait % 1_000_000L)); }
                                        catch (InterruptedException ie) { Thread.currentThread().interrupt(); return; }
                                    } else if (wait < -500_000_000L) {
                                        baseNs = now; baseCount = count;
                                    }
                                }
                                if (count % 120 == 0) {
                                    long ms = Math.max(1L, (System.nanoTime() - rxStartNs) / 1_000_000L);
                                    DvrAgent.log("PLAY_RX_FPS_" + mode + " frames=" + count + " ms=" + ms + " fps=" + (count * 1000L / ms));
                                }
                                try { sink.onFrame(cur, WIDTH, HEIGHT); } catch (Throwable ignored) {}
                                cur = (cur == a) ? b : a;
                            }
                        } finally {
                            try { in.close(); } catch (Throwable ignored) {}
                        }
                        if (generation != myGen) break;
                        total += count;
                        DvrAgent.log("PLAY_GST_END_" + mode + " frames=" + count);
                        if (!running || generation != myGen) break;
                        if (count == 0 && modeIndex + 1 < modes.length) {
                            DvrAgent.log("PLAY_GST_FALLBACK_" + mode);
                            modeIndex++;
                            continue;
                        }
                        break;
                    } catch (Throwable error) {
                        if (generation != myGen) break;
                        if (running) DvrAgent.log("PLAY_GST_ERR_" + mode + " frames=" + total + " " + error);
                        if (running && generation == myGen && total == 0 && modeIndex + 1 < modes.length) {
                            DvrAgent.log("PLAY_GST_FALLBACK_" + mode);
                            modeIndex++;
                            continue;
                        }
                        break;
                    } finally {
                        terminate(p);
                    }
                }
                if (generation == myGen && running) {
                    running = false;
                    try { sink.onEnd(); } catch (Throwable ignored) {}
                }
                if (generation == myGen) DvrAgent.log("PLAY_GST_END frames=" + total);
            }, "DvrPlayReader");
            reader.setDaemon(true);
            reader.start();
            return true;
        }

        private Process launch(String url, String pf, String mode) throws Exception {
            String pipeline;
            boolean soft = false;
            if ("h264".equals(mode)) {
                pipeline = "souphttpsrc location='" + url + "' ! "
                        + "queue max-size-buffers=0 max-size-bytes=8388608 max-size-time=0 ! "
                        + "qtdemux ! h264parse ! omxh264dec ! video/x-raw,format=BGRx ! "
                        + "videoscale ! video/x-raw,format=BGRx,width=" + WIDTH + ",height=" + HEIGHT + " ! "
                        + "videoconvert ! video/x-raw,format=RGBA ! fdsink fd=1";
            } else if ("h265".equals(mode)) {
                pipeline = "souphttpsrc location='" + url + "' ! "
                        + "queue max-size-buffers=0 max-size-bytes=8388608 max-size-time=0 ! "
                        + "qtdemux ! h265parse ! omxh265dec ! video/x-raw,format=BGRx ! "
                        + "videoscale ! video/x-raw,format=BGRx,width=" + WIDTH + ",height=" + HEIGHT + " ! "
                        + "videoconvert ! video/x-raw,format=RGBA ! fdsink fd=1";
            } else {
                soft = true;
                pipeline = "souphttpsrc location='" + url + "' ! "
                        + "queue max-size-buffers=0 max-size-bytes=8388608 max-size-time=0 ! "
                        + "qtdemux ! decodebin ! videoscale ! video/x-raw,width=" + WIDTH + ",height=" + HEIGHT + " ! "
                        + "videoconvert ! video/x-raw,format=RGBA ! fdsink fd=1";
            }
            String cmd = "echo $$ > " + pf + "; exec /usr/bin/gst-launch-1.0 -q " + pipeline;
            ProcessBuilder pb = new ProcessBuilder("/bin/sh", "-c", cmd);
            pb.redirectError(new File("/tmp/dvr_play_gst_" + mode + ".log"));
            return pb.start();
        }

        public void setPaused(boolean pause) {
            if (!running || process == null || paused == pause) return;
            paused = pause;
            String pf = pidFile;
            if (pf == null) return;
            try {
                runShellQuiet("kill -" + (pause ? "STOP" : "CONT") + " $(cat " + pf + ") 2>/dev/null");
                DvrAgent.log("PLAY_GST_" + (pause ? "PAUSE" : "RESUME"));
            } catch (Throwable error) {
                DvrAgent.log("PLAY_GST_PAUSE_ERR " + error);
            }
        }

        public synchronized void stop() {
            boolean was = running || process != null;
            generation++;
            running = false;
            if (paused) {
                paused = false;
                String pf = pidFile;
                if (pf != null) {
                    runShellQuiet("kill -CONT $(cat " + pf + ") 2>/dev/null");
                }
            }
            Process p = process;
            process = null;
            terminate(p);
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
        byte[] data;
        try {
            conn.setConnectTimeout(5000);
            conn.setReadTimeout(15000);
            conn.setRequestMethod("GET");
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) throw new IllegalStateException("HTTP " + code);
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
        } finally {
            conn.disconnect();
        }
        DvrAgent.log("CAM_PHOTO_GET " + name + " bytes=" + data.length);
        return decodeJpeg(data, maxW, maxH);
    }

    /** 异步读取列表缩略图：把文件路径中的 SD 段换成 thumb，超时设短，失败不影响连接和播放。 */
    public DvrAdapter.Photo fetchThumb(String name, int maxW, int maxH) throws Exception {
        Exception last = null;
        for (String path : thumbCandidates(name)) {
            HttpURLConnection conn = null;
            try {
                String url = path.startsWith("http://") || path.startsWith("https://")
                        ? path : FilePlayerImpl.urlFor(path);
                conn = (HttpURLConnection) new URL(url).openConnection();
                conn.setConnectTimeout(1500);
                conn.setReadTimeout(2500);
                conn.setRequestMethod("GET");
                int code = conn.getResponseCode();
                if (code < 200 || code >= 300) throw new IllegalStateException("HTTP " + code);
                byte[] data;
                try (InputStream in = conn.getInputStream(); java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream()) {
                    byte[] buf = new byte[8192];
                    int n, total = 0;
                    while ((n = in.read(buf)) > 0) {
                        total += n;
                        if (total > 2 * 1024 * 1024) throw new IllegalStateException("thumb too large");
                        out.write(buf, 0, n);
                    }
                    data = out.toByteArray();
                }
                return decodeJpeg(data, maxW, maxH);
            } catch (Exception error) {
                last = error;
            } finally {
                if (conn != null) conn.disconnect();
            }
        }
        throw last != null ? last : new IllegalStateException("no thumb candidate");
    }

    private static String[] thumbCandidates(String name) {
        String raw = name == null ? "" : name.trim();
        if (raw.startsWith("http://") || raw.startsWith("https://")) return new String[] { raw };
        String s = raw;
        int q = s.indexOf('?');
        if (q >= 0) s = s.substring(0, q);
        while (s.startsWith("/")) s = s.substring(1);
        if (s.startsWith("SD/")) s = "thumb/" + s.substring(3);
        else if (s.contains("/SD/")) s = s.replace("/SD/", "/thumb/");
        else if (!s.startsWith("thumb/")) s = "thumb/" + s;
        java.util.ArrayList<String> out = new java.util.ArrayList<>();
        out.add(s);
        String lower = s.toLowerCase(Locale.US);
        if (lower.endsWith(".mp4")) {
            String alt = s.substring(0, s.length() - 4) + ".JPG";
            if (!out.contains(alt)) out.add(alt);
            alt = s.substring(0, s.length() - 4) + ".jpg";
            if (!out.contains(alt)) out.add(alt);
        }
        return out.toArray(new String[0]);
    }

    private static DvrAdapter.Photo decodeJpeg(byte[] data, int maxW, int maxH) throws Exception {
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

    /** 拍照：优先让记录仪自己拍照并写入它的存储卡，再验证照片列表确实新增了文件。 */
public boolean snapshot() {
        Set<String> before = photoNameSet();
        String[][] attempts = {
                {"POST_JSON_API", "API_CameraCapture", "{\"custom\":1,\"cmd\":1001}"},
                {"GET_API_QUERY", "/vcam/cmd.cgi?cmd=API_CameraCapture&custom=1&cmd=1001", ""},
                {"GET_CONFIG_CAPTURE", "/cgi-bin/Config.cgi?action=set&property=Video&value=capture", ""},
                {"GET_NOVATEK", "/?custom=1&cmd=1001", ""}
        };
        for (String[] attempt : attempts) {
            String tag = attempt[0], resp;
            try {
                if ("POST_JSON_API".equals(tag)) {
                    resp = postJson(attempt[1], attempt[2]);
                } else {
                    resp = http("GET", "http://" + HOST + attempt[1], null, null);
                }
                DvrAgent.log("CAM_SNAPSHOT " + tag + " resp=" + abbreviate(resp, 180));
            } catch (Throwable error) {
                DvrAgent.log("CAM_SNAPSHOT_ERR " + tag + " " + error);
                continue;
            }
            // 即使返回格式因固件而异，也以记录仪照片列表是否新增为准。
            // 返回明确错误码时只快速确认一次，避免 4 个接口每个都空等 2 秒。
            boolean likelyOk = isOk(resp);
            int checks = likelyOk ? 4 : 1;
            for (int i = 0; i < checks; i++) {
                try { Thread.sleep(likelyOk ? 500 : 300); } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
                Set<String> after = photoNameSet();
                for (String n : after) if (!before.contains(n)) {
                    DvrAgent.log("CAM_SNAPSHOT_SAVED_ON_CARD " + tag + " file=" + n);
                    return true;
                }
            }
        }
        DvrAgent.log("CAM_SNAPSHOT_FAIL no new photo on card");
        return false;
    }

    /** 只查记录仪照片目录：新抓拍是否真的写进存储卡，以这个目录有没有新增文件为准。 */
    private Set<String> photoNameSet() {
        Set<String> out = new LinkedHashSet<>();
        try {
            String resp = http("GET", "http://" + HOST
                    + "/cgi-bin/Config.cgi?action=dir&property=photo&format=all&backward=0&count=40&from=0", null, null);
            for (String n : parseDirPhotoNames(resp)) if (n != null && n.length() > 0) out.add(n);
        } catch (Throwable error) {
            DvrAgent.log("CAM_SNAPSHOT_PHOTOLIST_ERR " + error);
        }
        return out;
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
        try {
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
            if (code >= 400) throw new IllegalStateException("HTTP " + code);
            return sb.toString();
        } finally {
            conn.disconnect();
        }
    }

    private static String requestSessionId() throws Exception {
        String resp = http("GET", "http://" + HOST + "/vcam/cmd.cgi?cmd=API_RequestSessionID", null, null);
        String data = extractDataString(resp);
        if (data == null) return null;
        return field(data, "acSessionId");
    }

    private static String http(String method, String urlStr, String sessionId, String body) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
        try {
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
            if (code >= 400) throw new IllegalStateException("HTTP " + code);
            return sb.toString();
        } finally {
            conn.disconnect();
        }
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





