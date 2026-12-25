package dvr35;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 通用行车记录仪适配接口。
 * 页面（DvrPage）只依赖本接口和通用数据模型；具体品牌在独立实现类中提供连接、接口、视频流和设置项。
 * 当前参考实现：{@link DdpaiClient}（盯盯拍 MINI3S）。
 */
interface DvrAdapter {
    /** 品牌/实现名，用于日志和页面提示。 */
    String brandName();
    /** 未连接时显示的默认型号。 */
    String defaultModel();
    /** 连接弹窗中显示的热点名称。 */
    String ssidText();

    String wifiConnect();
    String wifiDisconnect();

    Info fetchInfo() throws Exception;
    Lists fetchLists() throws Exception;
    SettingsSchema fetchSettings() throws Exception;
    /** 按 SettingItem.key 保存单个设置项，value 为该选项的原始值。 */
    boolean saveSetting(String key, String value);

    LiveStream createLiveStream();
    FilePlayer createFilePlayer();
    Photo fetchPhoto(String name, int maxW, int maxH) throws Exception;
    Photo fetchThumb(String name, int maxW, int maxH) throws Exception;
    String[] listLocalPhotos();
    Photo fetchLocalPhoto(String name, int maxW, int maxH) throws Exception;
    boolean deleteLocalPhoto(String name);
    boolean deleteEvent(String index, String name) throws Exception;
    boolean snapshot();
    void setAppLive(boolean on);
    String saveFrameJpeg(byte[] rgba, int w, int h) throws Exception;

    int liveWidth();
    int liveHeight();
    int fileWidth();
    int fileHeight();
    int fileFps();

    static DvrAdapter create() {
        return new DdpaiClient();
    }

    final class Info {
        public String model = "";
        public String version = "";
        public String nickname = "";
        public long capacityKb;
        public long spareKb;
    }

    final class Lists {
        public String[] normal = new String[0];
        public String[] event = new String[0];
        public String[] photo = new String[0];
        public Map<String, String> idxByName = new HashMap<String, String>();
    }

    final class Photo {
        public byte[] rgba;
        public int width;
        public int height;
    }

    /** 一个可选值：label 显示给用户，value 由适配器保存。 */
    final class Option {
        public final String label;
        public final String value;
        public Option(String label, String value) { this.label = label; this.value = value; }
    }

    /** 通用设置项：type 为 toggle / choice；key 由适配器和 saveSetting 约定。 */
    final class SettingItem {
        public final String key;
        public final String label;
        public final String type;
        public final String hint;
        public String value;
        public final List<Option> options;

        public SettingItem(String key, String label, String type, String value, String hint, List<Option> options) {
            this.key = key;
            this.label = label;
            this.type = type;
            this.value = value == null ? "" : value;
            this.hint = hint == null ? "" : hint;
            this.options = options == null ? new ArrayList<Option>() : options;
        }

        public boolean isToggle() { return "toggle".equals(type); }
        public boolean isChoice() { return "choice".equals(type); }

        public String displayValue() {
            for (Option o : options) if (o.value.equals(value)) return o.label;
            return value;
        }

        public Option optionFor(String v) {
            for (Option o : options) if (o.value.equals(v)) return o;
            return null;
        }
    }

    final class SettingsSchema {
        public final List<SettingItem> items = new ArrayList<SettingItem>();
        public SettingItem find(String key) {
            for (SettingItem it : items) if (it.key.equals(key)) return it;
            return null;
        }
    }

    interface LiveStream {
        interface Sink { void onFrame(byte[] rgba, int w, int h); }
        boolean start(Sink sink);
        void stop();
        boolean isRunning();
    }

    interface FilePlayer {
        interface Sink { void onFrame(byte[] rgba, int w, int h); void onEnd(); }
        boolean start(String name, Sink sink);
        void setPaused(boolean pause);
        void stop();
        boolean isRunning();
        boolean isPaused();
    }
}