package dvr35;

import de.vw.mib.configuration.SkinInformationReceiver;
import de.vw.mib.configuration.SkinInformationService;
import de.vw.mib.event.TouchEvent;
import de.vw.mib.graphics.Color;
import de.vw.mib.graphics.Color4b;
import de.vw.mib.graphics.Graphics3D;
import de.vw.mib.graphics.Rectangle;
import de.vw.mib.graphics.drawable.DrawableManager;
import de.vw.mib.graphics.drawable.image.ImageDrawable;
import de.vw.mib.graphics.drawable.shape.RectangleDrawable;
import de.vw.mib.graphics.image.BufferImage;
import de.vw.mib.graphics.image.ImageFormat;
import de.vw.mib.graphics.font.FontAttribs;
import de.vw.mib.widgets.AbstractWidget;
import de.vw.mib.widgets.Button;
import de.vw.mib.widgets.Container;
import de.vw.mib.widgets.TextArea;
import de.vw.mib.widgets.View;
import de.vw.mib.widgets.WindowWidget;
import de.vw.mib.widgets.controller.DefaultPushButtonController;
import de.vw.mib.widgets.controller.DefaultViewController;
import de.vw.mib.widgets.controller.WidgetController;
import de.vw.mib.widgets.event.OutEventAdapter;
import de.vw.mib.widgets.event.OutEventListener;
import de.vw.mib.widgets.internal.ServiceManager;
import de.vw.mib.widgets.models.WidgetModel;
import de.vw.mib.widgets.params.ButtonParams;
import de.vw.mib.widgets.params.TextAreaParams;
import de.vw.mib.widgets.params.ViewParams;
import de.vw.mib.widgets.params.WidgetParams;
import de.vw.mib.widgets.ui.ButtonUI;
import de.vw.mib.widgets.ui.TextAreaUI;
import de.vw.mib.widgets.ui.ViewUI;
import de.vw.mib.widgets.ui.WidgetUI;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 行车记录仪原生页面（贴合原车 ID.3 / MIB3 暗色卡片 UI）。
 * 数据目前为本地演示数据，真机接入后把 demo 数据换成记录仪 HTTP 接口。
 * 强调色跟随车机氛围灯 / HMI 主题色。
 */
final class DvrPage {
    private static final String BUILD_DATE = "2026-12-25";
    private static final String BUILD_TAG = buildTag();

    private static String buildTag() {
        try {
            Package p = DvrPage.class.getPackage();
            if (p != null && p.getName() != null && !p.getName().isEmpty()) {
                return p.getName().toUpperCase(Locale.ROOT);
            }
        } catch (Throwable ignored) {
        }
        return "—";
    }
    private static final String FONT = "VWTextCarUI-Regular.ttf";
    private static final String FONT_BOLD = "VWTextCarUI-Bold.ttf";
    private static final String FONT_HEAD = "VWHeadCarUI-Regular.ttf";
    private static final ScheduledExecutorService TIMER = DvrAgent.sharedScheduled("dvr.page.timer", "DvrPanelTimer");
    private static final ExecutorService NET = DvrAgent.sharedSingle("dvr.page.net", "DvrPanelNet");

    // 日间 / 夜间两套配色（直接对齐虚拟机原厂 HMI 实测色，主题强调色跟随氛围灯）
    private boolean day;
    private Color bg() { return day ? color(232, 238, 247) : color(10, 11, 14); }
    private Color card() { return day ? color(246, 247, 249) : color(30, 32, 36); }
    private Color tile() { return day ? color(224, 228, 234) : color(50, 53, 59); }
    private Color tileHi() { return day ? color(205, 212, 223) : color(64, 68, 76); }
    private Color screenBg() { return day ? color(210, 216, 225) : color(20, 22, 26); }
    private Color overlayBg() { return color(32, 36, 44); }
    private Color fg() { return day ? color(26, 28, 32) : color(242, 244, 247); }
    private Color muted() { return day ? color(62, 67, 76) : color(188, 192, 200); }
    private Color muted2() { return day ? color(90, 97, 110) : color(146, 152, 164); }
    private Color red() { return day ? color(190, 36, 28) : color(255, 81, 72); }
    private Color green() { return day ? color(22, 126, 76) : color(53, 194, 122); }
    private Color track() { return day ? color(204, 210, 220) : color(62, 66, 74); }
    private Color divider() { return day ? color(212, 218, 227) : color(66, 70, 78); }
    private Color iconTile() { return day ? color(214, 219, 227) : color(58, 62, 70); }
    private Color light() { return color(245, 247, 250); }

    private static final int FALLBACK_ACCENT = 0xC89500;
    private int accentRgb = FALLBACK_ACCENT;
    private SkinInformationReceiver themeReceiver;

    private Color accent() { return color((accentRgb >> 16) & 255, (accentRgb >> 8) & 255, accentRgb & 255); }
    private Color railBg() { return day ? color(242, 243, 245) : color(22, 24, 28); }
    private Color railStrip() { return day ? color(242, 242, 242) : color(0, 0, 0); }
    private Color railEdge() { return day ? color(196, 202, 212) : color(40, 44, 52); }
    private Color railHighlight() { return day ? color(244, 245, 247) : color(34, 36, 40); }
    private Color accentDark() {
        return colorHex(blendHex(accentRgb, 0x000000, day ? 0.36 : 0.28));
    }
    private Color cardBorder() { return day ? color(196, 203, 214) : color(44, 48, 56); }
    private Color colorHex(int rgb) {
        return color((rgb >> 16) & 255, (rgb >> 8) & 255, rgb & 255);
    }
    private static int blendHex(int a, int b, double t) {
        int ar = (a >> 16) & 255, ag = (a >> 8) & 255, ab = a & 255;
        int br = (b >> 16) & 255, bg = (b >> 8) & 255, bb = b & 255;
        int r = (int) Math.round(ar + (br - ar) * t);
        int g = (int) Math.round(ag + (bg - ag) * t);
        int bl = (int) Math.round(ab + (bb - ab) * t);
        return (r << 16) | (g << 8) | bl;
    }

    private static double ramp(double a, double b, int i, int n) {
        return n <= 1 ? b : a + (b - a) * i / (double) (n - 1);
    }

    private static final int RAIL_CURVE_R = 16;
    private static final int RAIL_LINE_X = 10;
    private static final int RAIL_SHADOW_FADE = 10;
    private static final int RAIL_SHADOW_W = RAIL_LINE_X + RAIL_CURVE_R + 2;
    private static final int SCENE_SS = 1;
    private static byte[] sceneDayPixels;
    private static byte[] sceneNightPixels;

    /**
     * 左侧内阴影位图：阴影右边界是栏体左边线的左缘（基线 x=10，上下端以 R=16 向右收圆）。
     * 阴影以 24px 宽度从边线向左平滑变淡；选中块伸到 x=0，阴影沿着圆角弧度同步转弯。
     */
    private void addRoundedShadowBitmap(int x, int y, int w, int h, double maxA,
                                        boolean roundTop, boolean roundBottom,
                                        double floor, double power) {
        if (h <= 0 || w <= 0) return;
        byte[] px = new byte[w * h * 4];
        for (int yy = 0; yy < h; yy++) {
            double xb = RAIL_LINE_X;
            if (roundTop && yy < RAIL_CURVE_R) {
                double t = RAIL_CURVE_R - (yy + 0.5);
                xb = RAIL_LINE_X + RAIL_CURVE_R
                        - Math.sqrt(Math.max(0.0, RAIL_CURVE_R * RAIL_CURVE_R - t * t));
            } else if (roundBottom && yy >= h - RAIL_CURVE_R) {
                double t = (yy + 0.5) - (h - RAIL_CURVE_R);
                xb = RAIL_LINE_X + RAIL_CURVE_R
                        - Math.sqrt(Math.max(0.0, RAIL_CURVE_R * RAIL_CURVE_R - t * t));
            }
            for (int xx = 0; xx < w; xx++) {
                double cx = xx + 0.5;
                double d = xb - cx;
                if (d <= 0.0 || d > RAIL_SHADOW_FADE) continue;
                double u = 1.0 - d / RAIL_SHADOW_FADE;
                double strength = maxA * (floor + (1.0 - floor) * Math.pow(u, power));
                int a = (int) Math.round(255.0 * Math.max(0.0, Math.min(0.88, strength)));
                if (a <= 0) continue;
                int p = (yy * w + xx) * 4;
                px[p] = 0; px[p + 1] = 0; px[p + 2] = 0; px[p + 3] = (byte) a;
            }
        }
        shapes.add(new Shape(x, y, w, h, w, h, px));
    }
    private void addActiveNavTile(int x, int y, int w, int h) {
        // 选中块：面状主题色轻微渐变；左侧 24px 渐淡内阴影；下方弧形漫反射光晕（中间实、两侧弱且平滑收拢）
        int top = blendHex(accentRgb, day ? 0xFFFFFF : 0xE8E8E8, day ? 0.12 : 0.10);
        int bottom = blendHex(accentRgb, 0x000000, day ? 0.10 : 0.08);
        if (day) {
            // 原厂白天选中块：阴影线左侧 10px 深色窄条；右侧 130px 自左上向右下衰减的白色高光，右下角自然收暗
            int aR = (accentRgb >> 16) & 255, aG = (accentRgb >> 8) & 255, aB = accentRgb & 255;
            byte[] tile = new byte[w * h * 4];
            int leftW = Math.min(RAIL_LINE_X, w);
            int rightW = Math.max(1, w - leftW);
            for (int yy = 0; yy < h; yy++) {
                double v = h <= 1 ? 0 : yy / (double) (h - 1);
                for (int xx = 0; xx < w; xx++) {
                    double p, q;
                    if (xx < leftW) {
                        double u = leftW <= 1 ? 0 : xx / (double) (leftW - 1);
                        p = 0.13 - 0.03 * u;
                        q = 0.17 + 0.14 * u;
                    } else {
                        double u = rightW <= 1 ? 0 : (xx - leftW) / (double) (rightW - 1);
                        p = Math.max(0.14, 0.36 - 0.11 * u - 0.13 * Math.pow(v, 0.65));
                        q = 0.08 * v * (1.0 - 0.2 * u);
                    }
                    double f = 1.0 - q;
                    int idx = (yy * w + xx) * 4;
                    tile[idx] = (byte) Math.max(0, Math.min(255, Math.round((aR * (1.0 - p) + 255.0 * p) * f)));
                    tile[idx + 1] = (byte) Math.max(0, Math.min(255, Math.round((aG * (1.0 - p) + 255.0 * p) * f)));
                    tile[idx + 2] = (byte) Math.max(0, Math.min(255, Math.round((aB * (1.0 - p) + 255.0 * p) * f)));
                    tile[idx + 3] = (byte) 255;
                }
            }
            shapes.add(new Shape(x, y, w, h, w, h, tile));
        } else {
            int cols = 8, rows = 8;
            for (int c = 0; c < cols; c++) {
                int x0 = x + w * c / cols;
                int x1 = x + w * (c + 1) / cols;
                double hx = cols <= 1 ? 0 : c / (double) (cols - 1);
                int leftCol = blendHex(top, 0x000000, 0.05 * hx);
                int rightCol = blendHex(bottom, 0x000000, 0.05 * hx);
                for (int r = 0; r < rows; r++) {
                    int y0 = y + h * r / rows;
                    int y1 = y + h * (r + 1) / rows;
                    double vy = rows <= 1 ? 0 : r / (double) (rows - 1);
                    addRR(x0, y0, Math.max(1, x1 - x0), Math.max(1, y1 - y0), 0,
                            colorHex(blendHex(leftCol, rightCol, vy)));
                }
            }
        }
        // 下方柔光光晕：锥形漫反射，中间最强、两侧平滑衰减到 0，随向下距离自然内收成弧形，不留生硬切边
        int glowH = 26;
        int fr = (bottom >> 16) & 255, fg = (bottom >> 8) & 255, fb = bottom & 255;
        double maxA = day ? 0.42 : 0.44;
        byte[] px = new byte[w * glowH * 4];
        for (int yy = 0; yy < glowH; yy++) {
            double ty = (yy + 0.5) / glowH;
            double ay = Math.pow(1.0 - ty, 1.65);
            for (int xx = 0; xx < w; xx++) {
                double dx = Math.abs(xx - (w - 1) / 2.0) / (w / 2.0);
                if (dx >= 1.0) continue;
                double ax = Math.pow(1.0 - dx * dx, 1.35);
                int a = (int) Math.round(255.0 * maxA * ax * ay);
                if (a <= 0) continue;
                int p = (yy * w + xx) * 4;
                px[p] = (byte) fr; px[p + 1] = (byte) fg; px[p + 2] = (byte) fb; px[p + 3] = (byte) a;
            }
        }
        shapes.add(new Shape(x, y + h, w, glowH, w, glowH, px));
        if (!day) {
            // 夜间：分界线右侧叠一层半透明白提浅，左侧 10px 保留内阴影
            int lw = Math.max(0, w - RAIL_LINE_X), lh = h;
            if (lw > 0) {
                byte[] light = new byte[lw * lh * 4];
                int la = (int) Math.round(255.0 * 0.06);
                for (int p = 0; p < light.length; p += 4) {
                    light[p] = (byte) 255; light[p + 1] = (byte) 255; light[p + 2] = (byte) 255; light[p + 3] = (byte) la;
                }
                shapes.add(new Shape(x + RAIL_LINE_X, y, lw, lh, lw, lh, light));
            }
            addRoundedShadowBitmap(x, y, RAIL_SHADOW_W, h, 0.44, false, false, 0.0, 2.4);
        }
    }

    /** 整个左侧标签栏通高的内阴影：从阴影线向系统常驻区贯穿整段窄条平滑渐淡到 0，浑然一体。 */
    private void addRailLineShadow(int sy, int sh) {
        boolean full = (sy == 0 && sh >= H);
        double maxA = day ? 0.112 : 0.26;
        double power = day ? 1.65 : 1.9;
        addRoundedShadowBitmap(0, sy, RAIL_SHADOW_W, sh, maxA, full, full, 0.0, power);
    }
    /** 左侧菜单栏底色：左侧上下圆角，右侧贴内容区保持直角。 */
    private void addRailBg() {
        int x = RAIL_LINE_X, y = 0, w = NAV_W - RAIL_LINE_X, h = H, r = RAIL_CURVE_R;
        addRR(x, y, w, h, r, railBg());
        addRR(x + w - r, y, r, r, 0, railBg());
        addRR(x + w - r, y + h - r, r, r, 0, railBg());
    }
    private void addCardBox(int x, int y, int w, int h, int r) {
        // 日间白色面 + 浅描边，和 242 系统底色拉开边界；夜间保持原来的无描边深色卡
        if (day) {
            addRR(x, y, w, h, r, cardBorder());
            addRR(x + 1, y + 1, w - 2, h - 2, Math.max(0, r - 1), card());
        } else {
            addRR(x, y, w, h, r, card());
        }
    }

    private void addTileBox(int x, int y, int w, int h, int r) {
        addRR(x, y, w, h, r, tile());
    }

    private Color accentFg() {
        double lum = 0.299 * ((accentRgb >> 16) & 255) + 0.587 * ((accentRgb >> 8) & 255) + 0.114 * (accentRgb & 255);
        return lum > (day ? 105 : 150) ? color(16, 18, 22) : color(250, 250, 250);
    }

    private final Container stage;
    private final Container host;   // 实际挂载的父容器：Screen 根，HMI 切屏不会动它
    private final View view;
    private View dockHome;
    private final int leftInset;
    private final int baseY;
    private final int W;
    private final int H;
    private final List<WidgetModel> children = new ArrayList<>();
    private final List<Shape> shapes = new ArrayList<>();
    private volatile boolean closed;
    // 页面级圆角纹理缓存：各绘制层和多次 rebuild 共用，避免重复生成纹理；close 时统一释放
    private final RoundRectCache pageRoundCache = new RoundRectCache();
    RoundRectCache roundCache() { return pageRoundCache; }
    private java.util.concurrent.ScheduledFuture<?> maintenance;
    private volatile boolean attached;
    private boolean hiddenPaused;
    private TextArea recTimeLabel;

    // 状态
    private int tab = 0;              // 0 实时画面 1 我的文件 2 设置
    private int category = 0;         // 0 普通录像 1 紧急录像 2 照片
    private int page = 0;
    private boolean sortNewest = true;
    private volatile boolean connected;
    private volatile boolean connecting;
    private volatile int connGen;
    private int recSeconds;
    private volatile int recGen;
    private volatile int playGen;
    private volatile int photoGen;
    private int playerIndex = -1;
    private boolean playing;
    private int playPercent;
    private boolean playFullscreen;
    private boolean liveFullscreen;

    // 通用记录仪适配器（默认 DDPAI；其他品牌在 DvrAdapter.create() 中切换）
    private final DvrAdapter dvr = DvrAdapter.create();

    // 回放/照片
    private DvrAdapter.FilePlayer filePlayer;
    private volatile byte[] playFrame;
    private final Object playFrameLock = new Object();
    private byte[] playPendingFrame;
    private int playPendingW, playPendingH;
    private boolean playFramePending, playFramePostQueued;
    private volatile int playFrameW = dvr.fileWidth();
    private volatile int playFrameH = dvr.fileHeight();
    private volatile byte[] photoFrame;
    private volatile int photoFrameW;
    private volatile int photoFrameH;
    private boolean photoLoading;
    private boolean playerIsPhoto;
    private String playError = "";
    private boolean playEnded;
    private int playFrames;
    private long playUiStartMs;
    private int playTotalSec = 60;
    private int lastClockSec = -1;
    private String lastClockText = "";
    private TextArea playClockLabel;
    private TextArea playLoadingLabel;
    private String overlayChoiceKey;
    private boolean overlayConnect;
    private static final String UI_CONF_PATH = "/data/dvr-panel-agent/dvr-page.conf";
    private boolean autoConnect;
    private String connError = "";
    private int hbFails;
    private String deviceModel = dvr.defaultModel();
    private String deviceVersion = "";
    private long sdCapacityKb;
    private long sdSpareKb;
    private String[] normalFiles = new String[0];
    private String[] eventFiles = new String[0];
    private String[] photoFiles = new String[0];
    private final Map<String, String> fileIdx = new HashMap<String, String>();
    // 文件列表缩略图：按需异步抓取，LRU 缓存，不参与连接流程
    private final Object thumbLock = new Object();
    private final Map<String, DvrAdapter.Photo> thumbCache = new LinkedHashMap<String, DvrAdapter.Photo>(32, 0.75f, true) {
        protected boolean removeEldestEntry(Map.Entry<String, DvrAdapter.Photo> eldest) { return size() > 24; }
    };
    private final Set<String> thumbTried = new HashSet<String>();
    private final ExecutorService thumbExec = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "DvrThumbFetch");
        t.setDaemon(true);
        return t;
    });
    private final AtomicBoolean thumbRefreshQueued = new AtomicBoolean(false);
    // 设置项完全由 DvrAdapter.fetchSettings() 返回的 schema 驱动
    private DvrAdapter.SettingsSchema settings = new DvrAdapter.SettingsSchema();
    private String resolution = "—";
    private String loopTime = "—";

    // 实时画面（RTSP -> gstreamer raw RGBA -> HMI ImageDrawable）
    private DvrAdapter.LiveStream liveStream;
    private volatile byte[] liveFrame;
    private volatile int liveFrameW = dvr.liveWidth();
    private volatile int liveFrameH = dvr.liveHeight();
    private boolean liveFrameShown;
    private boolean liveOverlayDismissed;
    private final Object liveLock = new Object();
    private long liveFrameSeq;
    private long livePaintSeq;
    private byte[] livePaintBuf;
    private byte[][] livePaintPool = new byte[4][];
    private int livePaintPoolIdx;
    private long liveLastPostNs;
    private final AtomicBoolean liveUiPosted = new AtomicBoolean(false);
    private final List<WidgetModel> liveOverlayLabels = new ArrayList<>();
    private String actionMsg = "";
    private int actionGen;
    private int livePaints;
    private long liveLastPaintLog;
    private static final AtomicLong LIVE_IMAGE_ID = new AtomicLong(1_100_000_000L
            + (Math.abs(System.nanoTime() ^ (long) (Math.random() * 1_000_000_000L)) % 600_000_000L));

    // 演示数据

    private DvrPage(Container stage) {
        this.day = isSystemDayMode();
        loadUiPrefs();
        this.stage = stage;
        this.host = (Container) stage.getScreen();
        Container mainBar = DvrAgent.findNamed((Container) stage.getScreen(), "ScreenAreaMainBar", 6);
        int offset = mainBar == null ? 0 : Math.max(0, mainBar.getAbsX() + mainBar.get_width() - stage.getAbsX());
        this.W = Math.max(1, stage.get_width() - offset);
        this.H = Math.max(1, stage.get_height());
        int baseX = stage.getAbsX() - host.getAbsX() + offset;
        int baseY = stage.getAbsY() - host.getAbsY();
        this.leftInset = baseX;
        this.baseY = baseY;
        ViewParams params = geometry(new ViewParams(), baseX, baseY, W, H);
        params.colorBackground = bg();
        params.backgroundType = 1;
        params.opaque = true;
        params.covering = true;
        params.touchForwardingMode = 0;
        this.view = new View();
        this.view.init((WidgetParams) params, "DvrPanel.View", -1);
        this.view.setUI((WidgetUI) new ViewUI());
        this.view.setController((WidgetController) new DefaultViewController() {
            public boolean consumeTouchEvent(TouchEvent touchEvent) {
                int type = touchEvent.getType();
                if (type == TouchEvent.PRESS || type == TouchEvent.RELEASE)
                    DvrAgent.log("D_TOUCH type=" + type + " x=" + touchEvent.getX() + " y=" + touchEvent.getY());
                boolean childConsumed = super.consumeTouchEvent(touchEvent);
                // 顶部短横属于系统通知抽屉：这一区域没有点到本页控件时不要抢占触摸，
                // 否则会打断 SYSTEM_CONTROLCENTER_MAIN 的下拉并发手势。
                if (!childConsumed && type == TouchEvent.PRESS
                        && touchEvent.getY() <= 70
                        && touchEvent.getX() >= 650 && touchEvent.getX() <= 1150) {
                    DvrAgent.log("D_TOUCH_PASS_HANDLE x=" + touchEvent.getX() + " y=" + touchEvent.getY());
                    return false;
                }
                return view.is_activated();
            }
        });
        initTheme();
        DvrAgent.log("PAGE_INIT view w=" + W + " h=" + H + " stage=" + stage.get_width() + "x" + stage.get_height() + " offset=" + offset);
        rebuild();
        maintenance = TIMER.scheduleWithFixedDelay(() -> {
            if (closed || !attached) return;
            DvrAgent.later(() -> {
                try {
                    if (closed || !attached) return;
                    // 页面被新版 agent 热更新摘掉后，旧页面的定时器自行关闭退出
                    if (!isAttached()) { close(); return; }
                    boolean visible = true;
                    try { visible = view.is_visible(); } catch (Throwable ignored) {}
                    if (!visible) {
                        if (!hiddenPaused) {
                            hiddenPaused = true;
                            if (liveStream != null && liveStream.isRunning()) stopLiveStream();
                            DvrAgent.log("DVR_HIDDEN_PAUSE");
                        }
                        return;
                    }
                    if (hiddenPaused) {
                        hiddenPaused = false;
                        if (connected && tab == 0) startLiveStream();
                        DvrAgent.log("DVR_HIDDEN_RESUME");
                    }
                    if (refreshAccent()) rebuild();
                } catch (Throwable ignored) {}
            });
        }, 5, 5, TimeUnit.SECONDS);
    }

    private static final class EmptyUI implements WidgetUI {
        private WidgetModel widget;
        public void init() {}
        public void deInit() {}
        public WidgetModel getWidget() { return widget; }
        public void setWidget(WidgetModel widget) { this.widget = widget; }
        public void paint(Graphics3D g3d, de.vw.mib.widgets.models.ViewModel viewModel, WidgetModel w,
                          Rectangle clip, Rectangle bounds, boolean enabled, float alpha, int mode) {}
    }

    /** 左侧主菜单按钮上的 8 个小点，保持和原厂主菜单入口一致的外观。 */
    private static final class DockHomeUI implements WidgetUI {
        private final DvrPage page;
        private WidgetModel widget;
        private RectangleDrawable rect;
        private RoundRectCache roundCache;
        DockHomeUI(DvrPage page) { this.page = page; }
        public void init() {}
        public void deInit() {
            try { if (rect != null) rect.dispose(); } catch (Throwable ignored) {}
            rect = null;
            roundCache = null;
        }
        public WidgetModel getWidget() { return widget; }
        public void setWidget(WidgetModel widget) { this.widget = widget; }
        public void paint(Graphics3D g3d, de.vw.mib.widgets.models.ViewModel viewModel, WidgetModel w,
                          Rectangle clip, Rectangle bounds, boolean enabled, float alpha, int mode) {
            try {
                // 通知中心/控制中心展开时完全让位，不绘制 8 点遮住原厂的关闭叉号
                if (page != null && isControlCenterOpen(page.host)) return;
                DrawableManager dm = g3d.getDrawableManager();
                // 左侧栏遮罩：夜间黑色，日间跟随系统左侧浅色卡片
                if (rect == null) rect = dm.createRectangleDrawable();
                boolean systemDay = isSystemDayMode();
                rect.setColor(systemDay ? new Color4b(242, 242, 242, 255) : new Color4b(0, 0, 0, 255));
                rect.set(0, 0, w.get_width(), w.get_height());
                rect.draw();
                if (roundCache == null && page != null) roundCache = page.roundCache();
                if (roundCache == null) return;
                try { g3d.setBlendingEnabled(true); } catch (Throwable ignored) {}
                int dot = 11, gapX = 6, gapY = 6, cols = 4, rows = 2;
                int totalW = cols * dot + (cols - 1) * gapX;
                int totalH = rows * dot + (rows - 1) * gapY;
                int left = 97 - totalW / 2;
                int top = 65 - totalH / 2;
                int rgb = page == null ? 0xECECEC : page.accentRgb;
                int rr = (rgb >> 16) & 255, gg = (rgb >> 8) & 255, bb = rgb & 255;
                for (int r = 0; r < rows; r++) {
                    for (int c = 0; c < cols; c++) {
                        // 原厂主菜单是圆角小方点，4×2 紧凑排列，不是圆点
                        roundCache.draw(dm, left + c * (dot + gapX), top + r * (dot + gapY), dot, dot, 2, rr, gg, bb);
                    }
                }
            } catch (Throwable ignored) {}
        }
    }

    private static View createDockHome(int x, int y, int w, int h, Container host, DvrPage page, Runnable action) {
        ViewParams params = geometry(new ViewParams(), x, y, w, h);
        params.colorBackground = new Color(new Color4b(0, 0, 0, 0));
        params.backgroundType = 1;
        params.opaque = false;
        params.covering = false;
        params.touchForwardingMode = 0;
        View hotspot = new View();
        hotspot.init((WidgetParams) params, "DvrPanel.DockHome", -1);
        hotspot.setUI((WidgetUI) new DockHomeUI(page));
        hotspot.setController((WidgetController) new DefaultViewController() {
            private boolean down;
            public boolean consumeTouchEvent(TouchEvent touchEvent) {
                int type = touchEvent.getType();
                if (type == TouchEvent.PRESS) {
                    if (isControlCenterOpen(host)) {
                        down = false;
                        DvrAgent.log("DOCK_HOME_PASS_NOTIF");
                        return false;
                    }
                    down = true;
                    try { playFeedbackToneTap(); } catch (Throwable ignored) {}
                    DvrAgent.log("DOCK_HOME_TAP");
                    try { action.run(); } catch (Throwable error) { DvrAgent.log("DOCK_HOME_ERROR " + error); }
                    return true;
                }
                if (type == TouchEvent.RELEASE) {
                    down = false;
                    return true;
                }
                return down;
            }
        });
        return hotspot;
    }

    private static boolean isControlCenterOpen(Container host) {
        try {
            return findOpenControlCenter(host, 9);
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean findOpenControlCenter(WidgetModel w, int depth) {
        if (w == null || depth < 0) return false;
        try {
            if (w instanceof WindowWidget) {
                WindowWidget win = (WindowWidget) w;
                if (win.get_width() >= 300 && win.get_height() >= 300
                        && win.get_y() > -win.get_height() / 2
                        && isControlCenterWindow(win) && effectiveVisible(win)) {
                    return true;
                }
            }
            if (w instanceof Container) {
                WidgetModel[] children = ((Container) w).getChildren();
                if (children != null) for (WidgetModel child : children) {
                    if (findOpenControlCenter(child, depth - 1)) return true;
                }
            }
        } catch (Throwable ignored) {}
        return false;
    }

    /** 通知中心打开时，左侧状态区的「叉号」一击关闭；未打开时完全放行给原厂 MainBar。 */
    private static View createDockNotifClose(int x, int y, int w, int h, Container host) {
        ViewParams params = geometry(new ViewParams(), x, y, w, h);
        params.colorBackground = new Color(new Color4b(0, 0, 0, 0));
        params.backgroundType = 1;
        params.opaque = false;
        params.covering = false;
        params.touchForwardingMode = 0;
        View hotspot = new View();
        hotspot.init((WidgetParams) params, "DvrPanel.DockNotif", -1);
        hotspot.setUI((WidgetUI) new EmptyUI());
        hotspot.setController((WidgetController) new DefaultViewController() {
            private boolean down;
            public boolean consumeTouchEvent(TouchEvent touchEvent) {
                int type = touchEvent.getType();
                if (type == TouchEvent.PRESS) {
                    WindowWidget win = findOpenControlCenterWindow(host);
                    if (win == null) { down = false; DvrAgent.log("NOTIF_HOTSPOT_NOWIN"); return false; }
                    down = true;
                    DvrAgent.log("NOTIF_CLOSE_TAP");
                    try { win.set_state(0); host.repaint(); } catch (Throwable error) { DvrAgent.log("NOTIF_CLOSE_ERR " + error); }
                    return true;
                }
                if (type == TouchEvent.RELEASE) { boolean fire = down; down = false; return fire; }
                return down;
            }
        });
        return hotspot;
    }

    private static WindowWidget findOpenControlCenterWindow(Container host) {
        try {
            return findOpenWindowWidget(host, 9);
        } catch (Throwable ignored) {}
        return null;
    }

    private static WindowWidget findOpenWindowWidget(WidgetModel w, int depth) {
        if (w == null || depth < 0) return null;
        if (w instanceof WindowWidget) {
            WindowWidget win = (WindowWidget) w;
            try {
                String cls = win.getClass().getName();
                if (cls.endsWith("WindowWidget") && win.get_width() >= 300 && win.get_height() >= 300
                        && win.get_y() > -win.get_height() / 2 && isControlCenterWindow(win) && effectiveVisible(win))
                    return win;
            } catch (Throwable ignored) {}
        }
        if (w instanceof Container) {
            WidgetModel[] ch = ((Container) w).getChildren();
            if (ch != null) for (WidgetModel child : ch) {
                WindowWidget found = findOpenWindowWidget(child, depth - 1);
                if (found != null) return found;
            }
        }
        return null;
    }

    private static boolean isControlCenterWindow(WidgetModel w) {
        try {
            WidgetModel p = w.getParent();
            int d = 0;
            while (p != null && d++ < 8) {
                String n = p.get_name();
                if (n != null && (n.contains("ControlCenter") || n.contains("NotificationCenter") || n.contains("StatusBarExpanded"))) return true;
                if ("ScreenAreaControlCenter".equals(n) || "SYSTEM_CONTROLCENTER_MAIN".equals(n)) return true;
                p = p.getParent();
            }
        } catch (Throwable ignored) {}
        return false;
    }

    private static boolean effectiveVisible(WidgetModel w) {
        try {
            int d = 0;
            while (w != null && d++ < 20) {
                if (!w.is_visible()) return false;
                w = w.getParent();
            }
            return true;
        } catch (Throwable ignored) { return false; }
    }

    private static boolean isSystemDayMode() {
        try {
            SkinInformationService sis = ServiceManager.skinInformationService;
            return sis != null && sis.getCurrentSkinMode() == SkinInformationService.SKINMODE_DAY;
        } catch (Throwable ignored) { return false; }
    }

    static DvrPage open(Container stage) {
        DvrPage page = new DvrPage(stage);
        WidgetModel[] current = page.host.getChildren();
        // 左侧中间的小方块「主菜单/返回」热区：只覆盖该按钮，避开上方话筒图标和下方空调区域
        int dockW = page.leftInset;
        int hy = 285;
        int hh = 175;
        if (dockW > 20) {
            page.dockHome = createDockHome(0, hy, dockW, hh, page.host, page, page::close);
        }
        page.mountBelowSystemOverlays();
        page.attached = true;
        page.view.init();
        page.view.activate();
        if (page.dockHome != null) {
            page.dockHome.init();
            page.dockHome.activate();
        }
        DvrAgent.log("DVR_HOTSPOT left=" + page.leftInset + " baseY=" + page.baseY);
        return page;
    }

    boolean isMounted() {
        return attached && view.is_activated();
    }

    boolean isAttached() {
        if (!attached) return false;
        WidgetModel[] current = host.getChildren();
        if (current == null) return false;
        for (WidgetModel child : current) if (child == view) return true;
        return false;
    }

    /** 把页面插在系统浮层（泊车/OPS、通知控制中心、弹窗）下面，避免盖住顶部下拉把手和通知抽屉。 */
    private void mountBelowSystemOverlays() {
        WidgetModel[] current = host.getChildren();
        if (current == null) return;
        List<WidgetModel> list = new ArrayList<>();
        for (WidgetModel w : current) if (w != view && w != dockHome) list.add(w);
        int viewAnchor = list.size();
        int parkingAnchor = list.size();
        int controlCenterAnchor = list.size();
        for (int i = 0; i < list.size(); i++) {
            String n = list.get(i).get_name();
            if ("ScreenAreaSpaceGesture".equals(n) && viewAnchor == list.size()) viewAnchor = i;
            if ("ScreenAreaParking".equals(n) && parkingAnchor == list.size()) parkingAnchor = i;
            if ("ScreenAreaControlCenter".equals(n) && controlCenterAnchor == list.size()) controlCenterAnchor = i;
        }
        if (viewAnchor == list.size()) {
            viewAnchor = parkingAnchor != list.size() ? parkingAnchor : controlCenterAnchor;
        }
        // 页面本体在系统手势层之下；左侧热区要盖过原厂 MainBar 的主菜单按钮，
        // 但仍放在 Parking / ControlCenter / 系统弹窗之下。
        int dockAnchor = parkingAnchor != list.size() ? parkingAnchor : controlCenterAnchor;
        if (dockHome != null) list.add(dockAnchor, dockHome);
        list.add(viewAnchor, view);
        host.setChildren(list.toArray(new WidgetModel[0]));
    }

    /** 保持页面位于系统浮层下方；HMI 如果重排了根容器，重新插回原层级。 */
    void resumeVisible() {
        if (!attached) return;
        try {
            view.set_visible(true);
            if (dockHome != null) dockHome.set_visible(true);
            ensureOnTop();
            if (hiddenPaused) {
                hiddenPaused = false;
                if (connected && tab == 0) startLiveStream();
                DvrAgent.log("DVR_HIDDEN_RESUME");
            }
            view.invalidate();
        } catch (Throwable error) {
            DvrAgent.log("DVR_RESUME_ERR " + error);
        }
    }

    void ensureOnTop() {
        if (!attached) return;
        WidgetModel[] current = host.getChildren();
        if (current == null || current.length == 0) return;
        mountBelowSystemOverlays();
        if (!view.is_activated()) {
            view.init();
            view.activate();
        }
        DvrAgent.log("REATTACH children=" + current.length);
        view.invalidate();
        view.repaint();
    }

    void close() {
        if (!attached || closed) return;
        attached = false;
        closed = true;
        if (maintenance != null) {
            try { maintenance.cancel(false); } catch (Throwable ignored) {}
            maintenance = null;
        }
        try {
            SkinInformationService sis = ServiceManager.skinInformationService;
            if (sis != null && themeReceiver != null) sis.removeSkinInformationReceiver(themeReceiver);
        } catch (Throwable ignored) {}
        themeReceiver = null;
        boolean hadLink = connected || connecting;
        connGen++;
        connected = false;
        connecting = false;
        stopPlayback();
        stopLiveStream();
        try { thumbExec.shutdownNow(); } catch (Throwable ignored) {}
        clearThumbs();
        liveStream = null;
        filePlayer = null;
        if (hadLink) scheduleWifiDisconnect(dvr);
        long c0 = System.nanoTime();
        try {
            if (view.is_activated()) view.deActivate();
        } finally {
            long c1 = System.nanoTime();
            WidgetModel[] next = Arrays.stream(host.getChildren())
                    .filter(widget -> widget != view && widget != dockHome).toArray(WidgetModel[]::new);
            host.setChildren(next);
            host.repaint();
            long c2 = System.nanoTime();
            if (dockHome != null) {
                try { if (dockHome.is_activated()) dockHome.deActivate(); } catch (Throwable ignored) {}
                try { dockHome.deInit(); } catch (Throwable ignored) {}
                dockHome = null;
            }
            view.deInit();
            try { pageRoundCache.clear(); } catch (Throwable ignored) {}
            children.clear();
            shapes.clear();
            long c3 = System.nanoTime();
            DvrAgent.log("DVR_CLOSE_MS deact=" + (c1 - c0) / 1_000_000L + " set=" + (c2 - c1) / 1_000_000L
                    + " deinit=" + (c3 - c2) / 1_000_000L + " total=" + (c3 - c0) / 1_000_000L);
        }
    }

    // ====================== 主题色跟随氛围灯 ======================

    private boolean refreshAccent() {
        try {
            SkinInformationService sis = ServiceManager.skinInformationService;
            if (sis == null) return false;
            boolean enabled = sis.isAmbientColorEnabled();
            int ambient = sis.getAmbientColor() & 0xFFFFFF;
            int rgb = FALLBACK_ACCENT;
            if (enabled && ambient != 0 && ambient != 0xFFFFFF) {
                rgb = normalizeAccent(ambient);
            }
            if (rgb != accentRgb) {
                DvrAgent.log("DVR_THEME_ACCENT enabled=" + enabled + " ambient=" + String.format("%06X", ambient)
                        + " -> " + String.format("%06X", rgb));
                accentRgb = rgb;
                return true;
            }
        } catch (Throwable error) {
            DvrAgent.log("DVR_THEME_ACCENT_ERROR " + error);
        }
        return false;
    }

    private static int normalizeAccent(int rgb) {
        float r = ((rgb >> 16) & 255) / 255f, g = ((rgb >> 8) & 255) / 255f, b = (rgb & 255) / 255f;
        float max = Math.max(r, Math.max(g, b)), min = Math.min(r, Math.min(g, b));
        float v = max, s = max <= 0 ? 0 : (max - min) / max, h;
        if (max == min) return FALLBACK_ACCENT;
        if (max == r) h = ((g - b) / (max - min)) / 6f;
        else if (max == g) h = (2 + (b - r) / (max - min)) / 6f;
        else h = (4 + (r - g) / (max - min)) / 6f;
        if (h < 0) h += 1;
        s = Math.max(s, 0.42f);
        v = Math.max(0.56f, Math.min(0.94f, v));
        float i = (float) Math.floor(h * 6), f = h * 6 - i;
        float p = v * (1 - s), q = v * (1 - f * s), t = v * (1 - (1 - f) * s);
        float nr, ng, nb;
        switch ((int) i % 6) {
            case 0: nr = v; ng = t; nb = p; break;
            case 1: nr = q; ng = v; nb = p; break;
            case 2: nr = p; ng = v; nb = t; break;
            case 3: nr = p; ng = q; nb = v; break;
            case 4: nr = t; ng = p; nb = v; break;
            default: nr = v; ng = p; nb = q; break;
        }
        return (Math.round(nr * 255) << 16) | (Math.round(ng * 255) << 8) | Math.round(nb * 255);
    }

    private void initTheme() {
        try {
            refreshAccent();
            SkinInformationService sis = ServiceManager.skinInformationService;
            if (sis == null || themeReceiver != null) return;
            themeReceiver = new SkinInformationReceiver() {
                public void receiveCurrentSkinMode(int mode) { onThemeChanged(); }
                public void receiveAmbientColorEnabled(boolean enabled) { onThemeChanged(); }
                public void receiveAmbientColor(int color) { onThemeChanged(); }
                public void receiveAmbientHmiAndSrgbColor(String hmi, String srgb) { onThemeChanged(); }
            };
            sis.addSkinInformationReceiver(themeReceiver);
        } catch (Throwable error) {
            DvrAgent.log("DVR_THEME_INIT_ERROR " + error);
        }
    }

    private void onThemeChanged() {
        DvrAgent.later(() -> {
            if (closed || !attached) return;
            try {
                boolean systemDay = isSystemDayMode();
                boolean modeChanged = (systemDay != day);
                day = systemDay;
                boolean accentChanged = refreshAccent();
                if (modeChanged || accentChanged) rebuild();
            } catch (Throwable error) {
                DvrAgent.log("DVR_THEME_REBUILD_ERROR " + error);
            }
        });
    }

    // ====================== 构建 ======================

    private void rebuild() {
        if (closed) return;
        synchronized (this) {
            children.clear();
            shapes.clear();
            liveOverlayLabels.clear();
            recTimeLabel = null;
            playClockLabel = null;
            playLoadingLabel = null;
            if (tab != 0 || !connected) liveFullscreen = false;
            addRR(0, 0, W, H, 0, bg());
            addShapeLayer();
            if (playerIndex >= 0) {
                if (!playFullscreen) buildSidebar(1);
                buildPlayer();
                apply();
                return;
            }
            if (overlayChoiceKey != null) {
                buildChoicePopup();
                apply();
                return;
            }
            if (overlayConnect) {
                buildConnectPopup();
                apply();
                return;
            }
            if (tab == 0 && liveFullscreen) {
                buildLiveFullscreen();
                apply();
                return;
            }
            buildSidebar(tab);
            if (tab == 0) buildLive();
            else if (tab == 1) buildFiles();
            else buildSettings();
            buildFooter();
            apply();
        }
    }

    private void apply() {
        view.set_colorBackground(bg());
        WidgetModel[] arr = children.toArray(new WidgetModel[0]);
        long t0 = System.nanoTime();
        WidgetModel[] old = view.getChildren();
        if (old != null) old = Arrays.copyOf(old, old.length);
        if (old != null) {
            for (WidgetModel w : old) {
                if (w == null) continue;
                try { if (w.is_activated()) w.deActivate(); } catch (Throwable ignored) {}
            }
        }
        view.setChildren(arr);
        if (old != null) {
            for (WidgetModel w : old) {
                if (w == null) continue;
                try { w.deInit(); } catch (Throwable ignored) {}
            }
        }
        long t1 = System.nanoTime();
        if (view.is_activated()) {
            for (WidgetModel c : arr) {
                try {
                    if (c.getView() == null && c instanceof AbstractWidget) ((AbstractWidget) c).setView(view);
                    WidgetController ctl = c.getController();
                    if (ctl != null) ctl.init();
                    c.activate();
                } catch (Throwable error) {
                    DvrAgent.log("ACTIVATE_ERROR " + error);
                }
            }
        }
        long t2 = System.nanoTime();
        view.invalidate();
        view.repaint();
        try { host.repaint(); } catch (Throwable ignored) {}
        try { if (dockHome != null) { dockHome.invalidate(); dockHome.repaint(); } } catch (Throwable ignored) {}
        long t3 = System.nanoTime();
        DvrAgent.log("DVR_BUILD_MS tab=" + tab + " n=" + arr.length
                + " set=" + (t1 - t0) / 1_000_000L + " act=" + (t2 - t1) / 1_000_000L
                + " inv=" + (t3 - t2) / 1_000_000L + " total=" + (t3 - t0) / 1_000_000L);
    }

    private static final int NAV_W = 140;

    private void buildSidebar(int active) {
        // 侧栏：阴影线左侧窄条保持系统常驻区底色，栏体左侧上下圆角、右侧贴内容区为直角
        addRR(0, 0, RAIL_LINE_X, H, 0, railStrip());
        addRailBg();
        if (!day) addRR(NAV_W - 1, 0, 1, H, 0, railEdge());
        addRailLineShadow(0, H);

        String[] names = { "实时", "回放", "设置" };
        int itemH = 132;
        int navCx = (RAIL_LINE_X + NAV_W - 1) / 2; // 位于阴影线右缘与右侧边线之间居中
        for (int i = 0; i < 3; i++) {
            final int idx = i;
            int yy = i * itemH;
            boolean sel = active == i;
            Color itemBg = sel ? accent() : railBg();
            if (sel) addActiveNavTile(0, yy, NAV_W, itemH);
            int cy = yy + 48;
            if (sel) {
                // 选中态：与原厂一致，直接用黑色线图标压在主题色选中块上，不加黑圆底
                drawSidebarIcon(i, navCx, cy, color(0, 0, 0), accent());
            } else {
                drawSidebarIcon(i, navCx, cy, fg(), railBg());
            }
            label("Nav" + i, names[i], RAIL_LINE_X, yy + 78, NAV_W - 1 - RAIL_LINE_X, 30, 22,
                    sel ? color(0, 0, 0) : fg(), 1, 1, sel ? FONT_BOLD : FONT);
            addClickable("NavHit" + i, "", 0, yy, NAV_W, itemH, 18, fg(), 1, () -> switchTab(idx));
        }

        // 底部只保留经典电源关闭图标；整块底部栏都是触摸区域
        int exitH = 132, exitY = H - exitH;
        Color footFg = day ? color(44, 44, 48) : color(196, 196, 200);
        drawPowerIcon(navCx, exitY + 58, footFg, railBg());
        addClickable("SideExitHit", "", 0, exitY, NAV_W, exitH, 18, fg(), 1, this::close);
    }

    
    /** 经典电源关闭图标：圆环顶部留口 + 中间竖杠，单张透明位图一次绘制。 */
    private void drawPowerIcon(int cx, int cy, Color col, Color bgCol) {
        int R = 19, box = 52;
        shapes.add(new Shape(2, cx - box / 2, cy - box / 2, box, box, R, col));
    }

    private void drawSidebarIcon(int kind, int cx, int cy, Color col, Color bgCol) {
        if (kind == 0) {
            // 摄像机：干净的空心机身 + 镜头环 + 取景块
            addRR(cx - 26, cy - 15, 40, 30, 9, col);
            addRR(cx - 21, cy - 10, 30, 20, 5, bgCol);
            addCircle(cx - 6, cy, 8, col);
            addCircle(cx - 6, cy, 4, bgCol);
            addRR(cx + 18, cy - 8, 9, 16, 4, col);
        } else if (kind == 1) {
            // 文件夹轮廓 + 两条简洁内页线
            addRR(cx - 22, cy - 19, 20, 12, 4, col);
            addRR(cx - 25, cy - 12, 50, 32, 9, col);
            addRR(cx - 21, cy - 8, 42, 24, 5, bgCol);
            addRR(cx - 14, cy - 2, 28, 3, 1, col);
            addRR(cx - 14, cy + 6, 20, 3, 1, col);
        } else {
            // 三条滑杆 + 空心滑块（照搬系统设置图标结构）
            addRR(cx - 24, cy - 15, 48, 4, 2, col);
            addRR(cx - 24, cy - 2, 48, 4, 2, col);
            addRR(cx - 24, cy + 11, 48, 4, 2, col);
            addRR(cx + 7, cy - 20, 12, 14, 4, col);
            addRR(cx + 10, cy - 16, 6, 6, 2, bgCol);
            addRR(cx - 16, cy - 7, 12, 14, 4, col);
            addRR(cx - 13, cy - 3, 6, 6, 2, bgCol);
            addRR(cx + 0, cy + 6, 12, 14, 4, col);
            addRR(cx + 3, cy + 10, 6, 6, 2, bgCol);
        }
    }
    private void switchTab(int idx) {
        if (tab == idx && playerIndex < 0 && overlayChoiceKey == null) return;
        tab = idx;

        overlayChoiceKey = null;
        if (playerIndex >= 0) {
            stopPlayback();
            playerIndex = -1;
        }
        if (connected) {
            if (idx == 0) startLiveStream(); else stopLiveStream();
        }
        rebuild();
    }

    private void drawTabPill(String id, String caption, int x, int y, int w, int h, boolean sel, Runnable action) {
        addSoftShadow(x, y, w, h, h / 2, 6, day ? 0.09 : 0.24);
        addRR(x, y, w, h, h / 2, sel ? accent() : tile());
        addClickable(id, caption, x, y, w, h, 20, sel ? accentFg() : muted(), 1, action, sel ? FONT_BOLD : FONT);
    }

    private void buildFooter() {
        if (actionMsg.isEmpty() || playerIndex >= 0) return;
        Color toastBg = overlayBg();
        Color toastFg = light();
        // 提示统一用浮层胶囊：其它页浮在右侧面板底部居中
        int pw = Math.min(520, W - 180 - 40);
        int px = NAV_W + 28 + (W - 192 - pw) / 2;
        int py = (tab == 0 && !liveFullscreen) ? (H - 24 - 110) : (H - 24 - 54);
        addRR(px, py, pw, 40, 20, toastBg);
        label("Foot", actionMsg, px + 16, py, pw - 32, 40, 15, toastFg, 1);
    }

    // 实时画面全屏预览：视频铺满整页，只保留左上角状态和右上角退出按钮
    private void buildLiveFullscreen() {
        addRR(0, 0, W, H, 0, screenBg());
        addVideoLayer(0, 0, W, H, true);
        addShapeLayer(shapes.size());
        if (connected) {
            Color livePillBg = day ? color(238, 241, 245) : overlayBg();
            Color livePillFg = day ? color(26, 28, 32) : light();
            addRR(24, 22, 190, 44, 22, livePillBg);
            addCircle(48, 44, 6, red());
            String rec = String.format("REC  %02d:%02d", recSeconds / 60, recSeconds % 60);
            recTimeLabel = label("RecTime", rec, 64, 22, 142, 44, 18, livePillFg, 0, 1, FONT_BOLD);
        }
        if (!liveFrameShown && !liveOverlayDismissed) {
            Color idleFg = day ? color(32, 32, 36) : light();
            Color idleSub = day ? color(86, 90, 98) : color(160, 172, 190);
            liveOverlayLabels.add((WidgetModel) label("LiveTitle", "记录仪已连接", 0, H / 2 - 54, W, 50, 34, idleFg, 1, 1, FONT_BOLD));
            liveOverlayLabels.add((WidgetModel) label("LiveHint", "正在启动实时画面…", 0, H / 2 + 4, W, 34, 20, idleSub, 1));
        }
        int fsW = 150, fsH = 54, fsX = W - 28 - fsW, fsY = H - 84;
        addRR(fsX, fsY, fsW, fsH, 27, day ? color(238, 241, 245) : overlayBg());
        addClickable("LiveFullscreenExit", "退出全屏", fsX, fsY, fsW, fsH, 19, day ? color(26, 28, 32) : light(), 1, () -> {
            liveFullscreen = false;
            rebuild();
        }, FONT_BOLD);
    }

    // ---------- 实时画面 ----------
    private void buildLive() {
        int X = NAV_W, Y = 0, VW = W - NAV_W, VH = H;
        Color sub = day ? color(86, 90, 98) : color(160, 172, 190);
        Color idleFg = day ? color(32, 32, 36) : light();
        boolean idleIdle = !connected && !connecting && connError.isEmpty();
        addRR(X, Y, VW, VH, 0, idleIdle ? (day ? color(52, 70, 86) : color(20, 30, 48)) : screenBg());
        if (idleIdle) addSceneBackground(X, Y, VW, VH, !day);
        // 实时画面同样铺满区域，按底部对齐裁掉上方多余部分，避免两侧留黑边并保住底部时间水印
        addVideoLayer(X, Y, VW, VH, true);
        addShapeLayer(shapes.size()); // 视频之上的胶囊/按钮，避免被实时画面盖住

        // 左上角状态胶囊（仅已连接显示 REC；连接中不再单独放左上角胶囊）
        // 实时画面同一套浮层控件：日间统一白底深字，夜间统一深色底浅字
        Color livePillBg = day ? color(238, 241, 245) : overlayBg();
        Color livePillFg = day ? color(26, 28, 32) : light();
        if (connected) {
            addRR(X + 24, Y + 22, 190, 44, 22, livePillBg);
            addCircle(X + 50, Y + 44, 6, red());
            String rec = String.format("REC  %02d:%02d", recSeconds / 60, recSeconds % 60);
            recTimeLabel = label("RecTime", rec, X + 66, Y + 22, 138, 44, 18, livePillFg, 0, 1, FONT_BOLD);
        }

        // 右上角保留全屏放到右下大按钮，左边 REC 下方放大“断开”，避免误触也更好点
        if (connected) {
            int fsW = 150, fsH = 54, fsX = X + VW - 24 - fsW, fsY = Y + VH - 24 - fsH;
            addRR(fsX, fsY, fsW, fsH, 27, livePillBg);
            addClickable("LiveFullscreen", "全屏", fsX, fsY, fsW, fsH, 20, livePillFg, 1, () -> {
                liveFullscreen = true;
                rebuild();
            }, FONT_BOLD);
            // 断开：视觉胶囊与 REC / 全屏同款同尺寸，热区向外扩一圈，既协调又好点
            int dsW = 150, dsH = 54, dsX = X + 24, dsY = Y + 102;
            addRR(dsX, dsY, dsW, dsH, 27, livePillBg);
            addClickable("LiveDisconnect", "断开", dsX, dsY, dsW, dsH, 20, livePillFg, 1, this::stopPreview, FONT_BOLD, 25, 14, 18);
        }

        // 中央状态区：未连接 / 连接中+取消 / 失败+重新连接 都集中在这里分行显示
        int cy = Y + VH / 2;
        if (connected) {
            if (!liveFrameShown && !liveOverlayDismissed) {
                liveOverlayLabels.add((WidgetModel) label("LiveTitle", "记录仪已连接", X, cy - 54, VW, 50, 34, idleFg, 1, 1, FONT_BOLD));
                liveOverlayLabels.add((WidgetModel) label("LiveHint", "正在启动实时画面…", X, cy + 4, VW, 34, 20, sub, 1));
            }
        } else if (connecting) {
            label("Connecting", "正在连接记录仪…", X, cy - 96, VW, 50, 32, idleFg, 1, 1, FONT_BOLD);
            label("ConnSub", "正在连接热点 " + ssidText(), X, cy - 40, VW, 34, 21, sub, 1);
            label("ConnTip", "请稍候，约 5–15 秒", X, cy, VW, 30, 18, sub, 1);
            int cw = 168, chh = 54, cx = X + (VW - cw) / 2, cty = cy + 48;
            addRR(cx, cty, cw, chh, 27, overlayBg());
            addClickable("CancelConn", "取消", cx, cty, cw, chh, 21, light(), 1, this::stopPreview, FONT_BOLD);
        } else if (!connError.isEmpty()) {
            String failTitle = connError.startsWith("记录仪连接已断开") ? "连接已断开" : "连接失败";
            label("ConnFailTitle", failTitle, X, cy - 92, VW, 48, 32, idleFg, 1, 1, FONT_BOLD);
            label("ConnSub", connError, X + 60, cy - 36, VW - 120, 34, 20, day ? red() : red(), 1);
            int rw = 204, rh = 58, rx = X + (VW - rw) / 2, ry = cy + 34;
            addRR(rx, ry, rw, rh, 29, accent());
            addClickable("Reconnect", "重新连接", rx, ry, rw, rh, 23, accentFg(), 1, this::confirmConnect, FONT_BOLD);
        } else {
            int bigW = 216, bigH = 58, bigX = X + (VW - bigW) / 2, bigY = cy + 12;
            label("IdleTitle", "行车记录仪未连接", X, cy - 108, VW, 44, 28, color(245, 247, 250), 1, 1, FONT_BOLD);
            label("IdleHint", "连接后可查看实时画面与管理录像", X, cy - 62, VW, 36, 24, color(227, 233, 241), 1);
            addRR(bigX, bigY, bigW, bigH, 29, accent());
            addClickable("ConnectBig", "连接记录仪", bigX, bigY, bigW, bigH, 21, accentFg(), 1, this::startConnect, FONT_BOLD);
        }
    }

    private String ssidText() {
        return dvr.ssidText();
    }

    private String storageSummary() {
        long used = Math.max(0L, sdCapacityKb - sdSpareKb);
        return String.format(Locale.US, "%.1f / %.1f GB", used / 1048576.0, sdCapacityKb / 1048576.0);
    }

    private void loadUiPrefs() {
        try {
            java.nio.file.Path path = java.nio.file.Paths.get(UI_CONF_PATH);
            if (java.nio.file.Files.isRegularFile(path)) {
                for (String line : java.nio.file.Files.readAllLines(path, java.nio.charset.StandardCharsets.UTF_8)) {
                    if ("autoConnect=1".equals(line.trim())) autoConnect = true;
                }
            }
        } catch (Throwable ignored) {}
    }

    private void saveUiPrefs() {
        try {
            java.nio.file.Files.write(java.nio.file.Paths.get(UI_CONF_PATH),
                    ("autoConnect=" + (autoConnect ? "1" : "0") + "\n").getBytes(java.nio.charset.StandardCharsets.UTF_8));
        } catch (Throwable ignored) {}
    }

    private static final long WIFI_KEEP_GRACE_MS = 90000L;
    private static final Object WIFI_GRACE_LOCK = new Object();
    private static java.util.concurrent.ScheduledFuture<?> wifiGraceFuture;

    private static java.util.concurrent.atomic.AtomicLong wifiGraceToken() {
        synchronized (System.getProperties()) {
            Object o = System.getProperties().get("dvr.wifi.graceToken");
            if (o instanceof java.util.concurrent.atomic.AtomicLong) return (java.util.concurrent.atomic.AtomicLong) o;
            java.util.concurrent.atomic.AtomicLong a = new java.util.concurrent.atomic.AtomicLong();
            System.getProperties().put("dvr.wifi.graceToken", a);
            return a;
        }
    }

    private static void cancelWifiGrace() {
        wifiGraceToken().incrementAndGet();
        synchronized (WIFI_GRACE_LOCK) {
            if (wifiGraceFuture != null) {
                wifiGraceFuture.cancel(false);
                wifiGraceFuture = null;
            }
        }
    }

    /** 退出页面/断开预览后热点关联保留 90 秒：期间再次连接直接复用，避免记录仪 AP 重新握手造成的 6–10 秒波动。 */
    private static void scheduleWifiDisconnect(final DvrAdapter d) {
        final java.util.concurrent.atomic.AtomicLong token = wifiGraceToken();
        final long mine = token.incrementAndGet();
        synchronized (WIFI_GRACE_LOCK) {
            if (wifiGraceFuture != null) wifiGraceFuture.cancel(false);
            wifiGraceFuture = DvrAgent.sharedScheduled("dvr.agent.wifi-grace", "DvrWifiGrace")
                    .schedule(() -> {
                        if (token.get() != mine) return;
                        synchronized (WIFI_GRACE_LOCK) { wifiGraceFuture = null; }
                        try {
                            d.wifiDisconnect();
                            DvrAgent.log("DVR_WIFI_GRACE_DISCONNECT");
                        } catch (Throwable error) {
                            DvrAgent.log("DVR_WIFI_GRACE_ERR " + error);
                        }
                    }, WIFI_KEEP_GRACE_MS, java.util.concurrent.TimeUnit.MILLISECONDS);
            DvrAgent.log("DVR_WIFI_GRACE_KEEP ms=" + WIFI_KEEP_GRACE_MS);
        }
    }

    private void startConnect() {
        if (connecting || connected) return;
        connError = "";
        if (autoConnect) {
            confirmConnect();
            return;
        }
        overlayConnect = true;
        rebuild();
    }

    private void confirmConnect() {
        overlayConnect = false;
        if (connecting || connected) return;
        cancelWifiGrace();
        connecting = true;
        connError = "";
        hbFails = 0;
        final int gen = ++connGen;
        clearThumbs();
        rebuild();
        NET.execute(() -> {
            long t0 = System.nanoTime();
            String wifi = dvr.wifiConnect();
            long tWifi = (System.nanoTime() - t0) / 1_000_000L;
            DvrAgent.log("DVR_WIFI_RESULT ms=" + tWifi + " " + wifi);
            if (gen != connGen) {
                dvr.wifiDisconnect();
                return;
            }
            DvrAdapter.Info info = null;
            if (wifi.startsWith("CONNECTED")) {
                for (int attempt = 0; attempt < 3 && info == null; attempt++) {
                    try {
                        if (attempt > 0) Thread.sleep(400);
                        long ti = System.nanoTime();
                        info = dvr.fetchInfo();
                        DvrAgent.log("DVR_INFO_MS ms=" + (System.nanoTime() - ti) / 1_000_000L);
                    } catch (Throwable error) {
                        DvrAgent.log("DVR_INFO_ERR attempt=" + attempt + " " + error);
                    }
                }
            }
            final DvrAdapter.Info fInfo = info;
            final String wifiResult = wifi;
            if (fInfo == null) {
                DvrAgent.later(() -> {
                    if (gen != connGen || !connecting) {
                        NET.execute(() -> dvr.wifiDisconnect());
                        return;
                    }
                    connecting = false;
                    connected = false;
                    NET.execute(() -> dvr.wifiDisconnect());
                    connError = wifiResult.startsWith("FAILED")
                            ? "连接记录仪热点失败，请确认记录仪已通电"
                            : "已连上热点，但读取记录仪接口失败";
                    DvrAgent.log("DVR_CONNECT_FAIL wifi=" + wifiResult);
                    rebuild();
                });
                return;
            }
            if (gen != connGen) {
                dvr.wifiDisconnect();
                return;
            }
            // 先让界面进入“已连接”并立即起实时流，列表和设置并行在后台补上，不再串行等待
            final long readyMs = (System.nanoTime() - t0) / 1_000_000L;
            DvrAgent.later(() -> {
                if (gen != connGen || !connecting) {
                    NET.execute(() -> dvr.wifiDisconnect());
                    return;
                }
                connecting = false;
                connected = true;
                connError = "";
                deviceModel = fInfo.model;
                deviceVersion = fInfo.version;
                sdCapacityKb = fInfo.capacityKb;
                sdSpareKb = fInfo.spareKb;
                category = 0;
                page = 0;
                recSeconds = 0;
                liveFrame = null;
                liveFrameShown = false;
                liveOverlayDismissed = false;
                actionMsg = "";
                rebuild();
                startLiveStream();
                tickRec(++recGen);
                scheduleLiveOverlayDismiss(gen);
                startHeartbeat(gen);
                DvrAgent.log("DVR_CONNECTED_UI ms=" + readyMs + " model=" + deviceModel);
            });
            final DvrAdapter.Lists[] listsBox = new DvrAdapter.Lists[1];
            final DvrAdapter.SettingsSchema[] settingsBox = new DvrAdapter.SettingsSchema[1];
            Thread tl = new Thread(() -> {
                try { listsBox[0] = dvr.fetchLists(); }
                catch (Throwable error) { DvrAgent.log("DVR_LIST_ERR " + error); listsBox[0] = new DvrAdapter.Lists(); }
            }, "DvrLoadLists");
            Thread ts = new Thread(() -> {
                try { settingsBox[0] = dvr.fetchSettings(); }
                catch (Throwable error) { DvrAgent.log("DVR_SETTINGS_ERR " + error); }
            }, "DvrLoadSettings");
            tl.setDaemon(true); ts.setDaemon(true);
            long tb = System.nanoTime();
            tl.start(); ts.start();
            try { tl.join(8000); } catch (InterruptedException ignored) {}
            try { ts.join(3000); } catch (InterruptedException ignored) {}
            DvrAgent.log("DVR_BG_LOAD_MS ms=" + (System.nanoTime() - tb) / 1_000_000L);
            final DvrAdapter.Lists fLists = listsBox[0];
            final DvrAdapter.SettingsSchema fSettings = settingsBox[0];
            DvrAgent.later(() -> {
                if (gen != connGen || !connected) return;
                if (fLists != null) {
                    normalFiles = fLists.normal;
                    eventFiles = fLists.event;
                    photoFiles = fLists.photo;
                    fileIdx.clear();
                    fileIdx.putAll(fLists.idxByName);
                }
                if (fSettings != null) {
                    settings = fSettings;
                    DvrAdapter.SettingItem resItem = fSettings.find("resolution");
                    resolution = resItem == null ? "—" : resItem.displayValue();
                    DvrAgent.log("DVR_SETTINGS_APPLIED items=" + fSettings.items.size() + " res=" + resolution);
                }
                DvrAgent.log("DVR_CONNECTED_BG totalMs=" + (System.nanoTime() - t0) / 1_000_000L
                        + " normal=" + (normalFiles == null ? 0 : normalFiles.length)
                        + " event=" + (eventFiles == null ? 0 : eventFiles.length)
                        + " photo=" + (photoFiles == null ? 0 : photoFiles.length));
                if (tab == 1) rebuild(); // 正在“我的文件”页时把列表刷出来
            });
        });
    }

    private void tickRec(final int gen) {
        TIMER.schedule(() -> DvrAgent.later(() -> {
            if (!connected || gen != recGen) return;
            recSeconds++;
            TextArea lab = recTimeLabel;
            if (tab == 0 && lab != null) {
                try {
                    lab.set_text(String.format("REC  %02d:%02d", recSeconds / 60, recSeconds % 60));
                } catch (Throwable error) {
                    DvrAgent.log("REC_TICK_ERROR " + error);
                }
            }
            tickRec(gen);
        }), 1000, TimeUnit.MILLISECONDS);
    }

    /** 轻量心跳：每隔 4 秒查一次记录仪接口，连续两次失败才判为断线，避免偶发超时误报。 */
    private void startHeartbeat(final int gen) {
        TIMER.schedule(() -> {
            if (!connected || gen != connGen) return;
            boolean visible = true;
            try { visible = view.is_visible(); } catch (Throwable ignored) {}
            // 被别的原生插件覆盖时暂停接口心跳请求，恢复可见后自动继续
            if (visible) {
                NET.execute(() -> {
                    boolean ok;
                    try {
                        ok = dvr.fetchInfo() != null;
                    } catch (Throwable error) {
                        ok = false;
                    }
                    final boolean good = ok;
                    DvrAgent.later(() -> {
                        if (!connected || gen != connGen) return;
                        if (good) {
                            hbFails = 0;
                        } else if (++hbFails >= 2) {
                            onLinkLost(gen);
                        }
                    });
                });
            }
            startHeartbeat(gen);
        }, 4000, TimeUnit.MILLISECONDS);
    }

    /** 已连接后检测到记录仪掉线：停止实时流和热点，中央回到失败/重新连接状态。 */
    private void onLinkLost(final int gen) {
        if (!connected || gen != connGen) return;
        connGen++;
        recGen++;
        connected = false;
        connecting = false;
        hbFails = 0;
        connError = "记录仪连接已断开，请检查电源后重试";
        clearThumbs();
        liveFrame = null;
        liveFrameShown = false;
        stopLiveStream();
        NET.execute(() -> dvr.wifiDisconnect());
        DvrAgent.log("DVR_LINK_LOST");
        rebuild();
    }

    private void stopPreview() {
        liveFullscreen = false;
        boolean hadLink = connected || connecting;
        connGen++;
        connecting = false;
        connected = false;
        hbFails = 0;
        overlayConnect = false;
        connError = "";
        recGen++;
        actionMsg = "";
        clearThumbs();
        liveFrame = null;
        liveFrameShown = false;
        stopLiveStream();
        if (hadLink) scheduleWifiDisconnect(dvr);
        rebuild();
    }

    private void startLiveStream() {
        if (!connected) return;
        if (liveStream != null && liveStream.isRunning()) return;
        if (liveStream == null) liveStream = dvr.createLiveStream();
        liveFrame = null;
        liveFrameShown = false;
        synchronized (liveLock) {
            liveFrameSeq = 0;
            livePaintSeq = -1;
            livePaintBuf = null;
            livePaintPool = new byte[4][];
            livePaintPoolIdx = 0;
        }
        liveLastPostNs = 0L;
        liveOverlayLabels.clear();
        livePaints = 0;
        boolean ok = liveStream.start((frame, w, h) -> {
            if (closed) return;
            synchronized (liveLock) {
                if (closed) return;
                // 生产者帧缓冲会循环复用：进入页面锁后立刻复制一份自有副本，避免 UI 异步绘制时读到被下一帧覆盖的半截数据（碎屏/花屏）
                if (liveFrame == null || liveFrame.length != frame.length) liveFrame = new byte[frame.length];
                System.arraycopy(frame, 0, liveFrame, 0, frame.length);
                liveFrameW = w;
                liveFrameH = h;
                liveFrameSeq++;
            }
            // 实时预览不是常驻页面，不再压到约 20fps；只保留“最多一个待处理重绘”防止队列堆积，尽量跑满记录仪 30fps
            if (liveUiPosted.compareAndSet(false, true)) {
                DvrAgent.later(() -> {
                    liveUiPosted.set(false);
                    onLiveFrame();
                });
            }
        });
        DvrAgent.log("LIVE_STREAM_START ok=" + ok + " connected=" + connected);
        if (ok) NET.execute(() -> dvr.setAppLive(true));
    }

    /** 连接成功提示最多展示约 2.6 秒；即使实时流迟迟没有首帧，也按时收起。 */
    private void scheduleLiveOverlayDismiss(final int gen) {
        TIMER.schedule(() -> DvrAgent.later(() -> {
            if (!connected || gen != connGen) return;
            liveOverlayDismissed = true;
            if (attached && tab == 0) rebuild();
            DvrAgent.log("LIVE_OVERLAY_DISMISSED timer");
        }), 2600, TimeUnit.MILLISECONDS);
    }

    private void stopLiveStream() {
        liveUiPosted.set(false);
        boolean wasRunning = liveStream != null && liveStream.isRunning();
        if (liveStream != null) liveStream.stop();
        if (wasRunning || connected) NET.execute(() -> dvr.setAppLive(false));
        synchronized (liveLock) {
            livePaintBuf = null;
            livePaintPool = new byte[4][];
            livePaintPoolIdx = 0;
            liveFrame = null;
        }
    }

    private void onLiveFrame() {
        try {
            if (!attached || !connected || tab != 0) return;
            if (!liveFrameShown && !liveOverlayDismissed) {
                liveFrameShown = true;
                liveOverlayDismissed = true;
                DvrAgent.log("LIVE_FIRST_FRAME w=" + liveFrameW + " h=" + liveFrameH);
                if (attached && tab == 0) rebuild();
            }
            view.repaint();
        } catch (Throwable error) {
            DvrAgent.log("LIVE_FRAME_UI_ERR " + error);
        }
    }

    private static String sensLabel(int v) {
        if (v <= 30) return "低";
        if (v <= 60) return "中";
        return "高";
    }

    private static int sensValue(String label) {
        return "低".equals(label) ? 25 : ("高".equals(label) ? 75 : 50);
    }

    private void flashAction(String msg) {
        actionMsg = msg == null ? "" : msg;
        final int gen = ++actionGen;
        TIMER.schedule(() -> DvrAgent.later(() -> {
            if (gen != actionGen) return;
            actionMsg = "";
            if (attached) rebuild();
        }), 3, TimeUnit.SECONDS);
    }

    private void emergency() {
        if (!connected) return;
        // MINI3S 没有手动紧急录像加锁接口，紧急录像由碰撞感应自动触发；这里直接跳到设置调灵敏度
        tab = 2;
        stopLiveStream();
        rebuild();
    }

    private static String[] removeNames(String[] arr, Set<String> names) {
        if (arr == null || arr.length == 0 || names == null || names.isEmpty()) return arr == null ? new String[0] : arr;
        java.util.ArrayList<String> keep = new java.util.ArrayList<String>();
        for (String n : arr) if (!names.contains(n)) keep.add(n);
        return keep.toArray(new String[0]);
    }

    // ---------- 我的文件 ----------
    private String[] currentList() {
        String[] base = category == 0 ? normalFiles : category == 1 ? eventFiles : photoFiles;
        if (base == null) return new String[0];
        String[] out = Arrays.copyOf(base, base.length);
        Arrays.sort(out, (a, b) -> {
            int c = timestamp14(a).compareTo(timestamp14(b));
            return sortNewest ? -c : c;
        });
        return out;
    }

    private int perPage() { return 8; }

    private void buildFiles() {
        // 文件列表直接铺在浅蓝色页面底上，不再套外层大卡片框
        int X = NAV_W + 20, Y = 16, VW = W - NAV_W - 40, VH = H - 32;
        int px = X, pw = VW;

        // 第一行：分类 + 排序（点击可切换最新/最早）
        String[] names = {"普通录像", "紧急录像", "照片"};
        int catW = 140, catH = 52, catGap = 10, catY = Y + 24;
        for (int i = 0; i < names.length; i++) {
            final int idx = i;
            drawTabPill("Cat" + i, names[i], px + i * (catW + catGap), catY, catW, catH, i == category, () -> {
                category = idx;
                page = 0;
                rebuild();
            });
        }
        int sortW = 132;
        int sortX = X + VW - 28 - sortW;
        addShadowedTileBox(sortX, catY, sortW, catH, catH / 2);
        addClickable("Sort", sortNewest ? "最新 ↓" : "最早 ↑", sortX, catY, sortW, catH, 20, day ? accentDark() : accent(), 1, () -> {
            sortNewest = !sortNewest;
            page = 0;
            rebuild();
        });

        // 第二行：文件数量 + 翻页
        int y2 = Y + 86, h2 = 44;
        String[] list = currentList();
        int pages = Math.max(1, (list.length + perPage() - 1) / perPage());
        int nextW = 112;
        int nextX = X + VW - 28 - nextW;
        int prevX = nextX - 84 - nextW;
        addShadowedTileBox(prevX, y2, nextW, h2, h2 / 2);
        addClickable("Prev", "上一页", prevX, y2, nextW, h2, 19, page > 0 ? fg() : muted2(), 1, () -> {
            if (page > 0) { page--; rebuild(); }
        });
        label("PageLabel", (page + 1) + " / " + pages, prevX + nextW, y2, 84, h2, 19, muted(), 1);
        addShadowedTileBox(nextX, y2, nextW, h2, h2 / 2);
        addClickable("Next", "下一页", nextX, y2, nextW, h2, 19, page < pages - 1 ? fg() : muted2(), 1, () -> {
            if (page < pages - 1) { page++; rebuild(); }
        });

        int start = page * perPage();
        final int base = start;
        int end = Math.min(list.length, start + perPage());
        int count = Math.max(0, end - start);
        label("CountLabel", "共 " + list.length + " 个文件", px, y2, 320, h2, 19, muted2(), 0);

        int listTop = Y + 136;
        int cols = 4, rows = 2, gap = 14;
        int cardW = (pw - gap * (cols - 1)) / cols;
        int cardH = (Y + VH - 24 - listTop - gap) / rows;
        for (int i = 0; i < count; i++) {
            String name = list[start + i];
            int c = i % cols, r = i / cols;
            int x = px + c * (cardW + gap);
            int y = listTop + r * (cardH + gap);
            final int cardIndex = i;
            addSoftShadow(x, y, cardW, cardH, 16, 8, day ? 0.10 : 0.26);
            addCardBox(x, y, cardW, cardH, 16);
            String up = name.toUpperCase(Locale.US);
            boolean isPhoto = up.endsWith(".JPG") || up.endsWith(".JPEG");
            String tag = isPhoto ? "照片" : (category == 1 ? "紧急录像" : "▶ 录像");
            int thumbX = x + 8, thumbY = y + 8, thumbW = cardW - 16, thumbH = cardH - 92;
            DvrAdapter.Photo thumb = getThumb(name);
            if (thumb != null && thumb.rgba != null && thumb.width > 0 && thumb.height > 0) {
                shapes.add(new Shape(thumbX, thumbY, thumbW, thumbH, thumb.width, thumb.height, thumb.rgba, true));
            } else {
                addRR(thumbX, thumbY, thumbW, thumbH, 10, screenBg());
                requestThumb(name);
            }
            int tagW = isPhoto ? 64 : (category == 1 ? 104 : 84);
            addAlphaRR(x + 16, y + 16, tagW, 26, 13, 20, 24, 30, 150);
            label("CardTag" + i, tag, x + 24, y + 16, tagW - 16, 26, 15, color(245, 247, 250), 0);
            label("CardTime" + i, prettyTime(name), x + 16, y + cardH - 62, cardW - 32, 32, 24, fg(), 0, 1, FONT_BOLD);
            String detail = isPhoto ? "记录仪照片"
                    : (resolution + " · " + durationLabel(guessDuration(name)));
            label("CardSub" + i, detail, x + 16, y + cardH - 30, cardW - 32, 20, 14, muted2(), 0);
            addClickable("Card" + i, "", x, y, cardW, cardH, 16, fg(), 1, () -> openPlayer(base + cardIndex));
        }
        if (count == 0) {
            label("Empty", connected ? "暂无文件" : "未连接记录仪", px, listTop + 80, pw, 46, 28, muted(), 1);
        }
    }

    private DvrAdapter.Photo getThumb(String name) {
        if (name == null) return null;
        synchronized (thumbLock) { return thumbCache.get(name); }
    }

    /** 只给当前列表页按需异步补缩略图；连接、列表、实时流都不等它。 */
    private void requestThumb(final String name) {
        if (name == null || name.isEmpty()) return;
        final int gen = connGen;
        synchronized (thumbLock) {
            if (thumbCache.containsKey(name) || !thumbTried.add(name)) return;
        }
        try {
            thumbExec.execute(() -> {
                if (closed || gen != connGen || !connected) return;
                if (tab != 1) {
                    synchronized (thumbLock) { thumbTried.remove(name); }
                    return;
                }
                try {
                    DvrAdapter.Photo p = dvr.fetchThumb(name, 320, 200);
                    if (p != null && p.rgba != null && p.width > 0 && p.height > 0) {
                        if (closed || gen != connGen || !connected) return;
                        synchronized (thumbLock) { thumbCache.put(name, p); }
                        queueThumbRefresh();
                    }
                } catch (Throwable error) {
                    DvrAgent.log("DVR_THUMB_ERR " + name + " " + error);
                }
            });
        } catch (Throwable ignored) {}
    }

    private void queueThumbRefresh() {
        if (!thumbRefreshQueued.compareAndSet(false, true)) return;
        TIMER.schedule(() -> {
            thumbRefreshQueued.set(false);
            DvrAgent.later(() -> {
                if (!closed && connected && tab == 1) rebuild();
            });
        }, 120, TimeUnit.MILLISECONDS);
    }

    private void clearThumbs() {
        synchronized (thumbLock) {
            thumbCache.clear();
            thumbTried.clear();
        }
    }

    private static String timestamp14(String name) {
        if (name == null) return "";
        Matcher m = Pattern.compile("(\\d{14})").matcher(name);
        return m.find() ? m.group(1) : name;
    }

    private static String prettyTime(String name) {
        String ts = timestamp14(name);
        if (ts == null || ts.length() < 13) return ts;
        return ts.substring(4, 6) + "-" + ts.substring(6, 8) + " " + ts.substring(8, 10) + ":" + ts.substring(10, 12);
    }

    private static boolean isPhotoName(String name) {
        String u = name == null ? "" : name.toUpperCase(Locale.US);
        return u.endsWith(".JPG") || u.endsWith(".JPEG");
    }

    private static int guessDuration(String name) {
        if (name == null) return 60;
        Matcher m = Pattern.compile("_(\\d{4})\\.(?:mp4|MP4)$").matcher(name);
        if (m.find()) {
            try {
                int sec = Integer.parseInt(m.group(1));
                if (sec > 0) return sec;
            } catch (Throwable ignored) {}
        }
        return 60;
    }

    /** 文件名末尾 _0060.mp4 表示 60 秒；这里把它显示成“1分钟”而不是设备级循环时长。 */
    private static String durationLabel(int sec) {
        if (sec <= 0) return "1分钟";
        if (sec < 60) return sec + "秒";
        int min = sec / 60;
        int rem = sec % 60;
        return rem == 0 ? (min + "分钟") : (min + "分" + rem + "秒");
    }

    private static String fmtClock(int sec) {
        if (sec < 0) sec = 0;
        return String.format(Locale.US, "%02d:%02d", sec / 60, sec % 60);
    }

    private void stopPlayback() {
        playGen++;
        photoGen++;
        if (filePlayer != null) filePlayer.stop();
        playFrame = null;
        synchronized (playFrameLock) {
            playPendingFrame = null;
            playFramePending = false;
            playFramePostQueued = false;
        }
        photoFrame = null;
        photoLoading = false;
        playerIsPhoto = false;
        playing = false;
        playEnded = false;
        playError = "";
        playPercent = 0;
        playFrames = 0;
        lastClockSec = -1;
        lastClockText = "";
    }

    private void openPlayer(int index) {
        String[] list = currentList();
        if (index < 0 || index >= list.length) return;
        stopPlayback();
        if (playerIndex < 0) playFullscreen = false;
        playerIndex = index;
        String name = list[index];
        if (isPhotoName(name)) {
            playerIsPhoto = true;
            photoLoading = true;
            playing = false;
            playTotalSec = 0;
            rebuild();
            startPhotoLoad(name);
        } else {
            playerIsPhoto = false;
            playing = true;
            playTotalSec = guessDuration(name);
            rebuild();
            startFilePlayback(name);
        }
    }

    private void startPhotoLoad(final String name) {
        final int gen = ++photoGen;
        NET.execute(() -> {
            try {
                final DvrAdapter.Photo p = dvr.fetchPhoto(name, 960, 540);
                DvrAgent.log("DVR_PHOTO_OK " + name + " " + p.width + "x" + p.height);
                DvrAgent.later(() -> {
                    if (closed || gen != photoGen || playerIndex < 0) return;
                    photoFrame = p.rgba;
                    photoFrameW = p.width;
                    photoFrameH = p.height;
                    photoLoading = false;
                    playError = "";
                    rebuild();
                });
            } catch (Throwable error) {
                DvrAgent.log("DVR_PHOTO_ERR " + name + " " + error);
                DvrAgent.later(() -> {
                    if (closed || gen != photoGen || playerIndex < 0) return;
                    photoLoading = false;
                    playError = "照片读取失败：" + error.getMessage();
                    rebuild();
                });
            }
        });
    }

    private void startFilePlayback(final String name) {
        final int gen = ++playGen;
        playError = "";
        playEnded = false;
        playing = true;
        playFrames = 0;
        playUiStartMs = System.currentTimeMillis();
        playPercent = 0;
        lastClockSec = -1;
        lastClockText = "";
        playFrame = null;
        synchronized (playFrameLock) {
            playPendingFrame = null;
            playFramePending = false;
            playFramePostQueued = false;
        }
        photoFrame = null;
        if (filePlayer == null) filePlayer = dvr.createFilePlayer();
        boolean ok = filePlayer.start(name, new DvrAdapter.FilePlayer.Sink() {
            public void onFrame(byte[] rgba, int w, int h) {
                if (gen != playGen) return;
                boolean post = false;
                synchronized (playFrameLock) {
                    if (playPendingFrame == null || playPendingFrame.length != rgba.length) {
                        playPendingFrame = new byte[rgba.length];
                    }
                    System.arraycopy(rgba, 0, playPendingFrame, 0, rgba.length);
                    playPendingW = w;
                    playPendingH = h;
                    playFramePending = true;
                    if (!playFramePostQueued) {
                        playFramePostQueued = true;
                        post = true;
                    }
                }
                if (post) DvrAgent.later(() -> onPlayerFrame(gen));
            }
            public void onEnd() {
                DvrAgent.later(() -> onPlayerEnd(gen));
            }
        });
        DvrAgent.log("PLAY_START name=" + name + " ok=" + ok + " dur=" + playTotalSec);
        if (!ok) {
            playing = false;
            playError = "无法启动回放解码";
            rebuild();
        }
    }

    private void onPlayerFrame(int gen) {
        if (closed) return;
        try {
            if (!attached || playerIndex < 0 || gen != playGen || playerIsPhoto) return;
            int fw, fh;
            synchronized (playFrameLock) {
                playFramePostQueued = false;
                if (!playFramePending || closed) return;
                fw = playPendingW;
                fh = playPendingH;
                if (closed) return;
                if (playFrame == null || playFrame.length != playPendingFrame.length) {
                    playFrame = new byte[playPendingFrame.length];
                }
                System.arraycopy(playPendingFrame, 0, playFrame, 0, playPendingFrame.length);
                playFramePending = false;
            }
            playFrameW = fw;
            playFrameH = fh;
            playFrames++;
            if (playFrames % 30 == 0) {
                long dt = Math.max(1, System.currentTimeMillis() - playUiStartMs);
                DvrAgent.log("PLAY_UI_FPS frames=" + playFrames + " ms=" + dt
                        + " fps=" + String.format(java.util.Locale.US, "%.1f", playFrames * 1000.0 / dt));
            }
            if (playFrames == 1 && playLoadingLabel != null) {
                try { playLoadingLabel.set_visible(false); } catch (Throwable ignored) {}
            }
            int total = Math.max(1, playTotalSec);
            double secsD = playFrames / (double) dvr.fileFps();
            if (secsD > total) secsD = total;
            int secs = (int) secsD;
            int pct = (int) Math.min(100, Math.round(secsD * 100.0 / total));
            playPercent = pct;
            if (secs != lastClockSec && playClockLabel != null) {
                lastClockSec = secs;
                String text = fmtClock(secs) + " / " + fmtClock(total);
                if (!text.equals(lastClockText)) {
                    lastClockText = text;
                    try { playClockLabel.set_text(text); } catch (Throwable ignored) {}
                }
            }
            view.repaint();
        } catch (Throwable error) {
            DvrAgent.log("PLAY_FRAME_UI_ERR " + error);
        }
    }

    private void onPlayerEnd(int gen) {
        if (!attached || playerIndex < 0 || gen != playGen || playerIsPhoto) return;
        playing = false;
        playEnded = true;
        playPercent = 100;
        DvrAgent.log("PLAY_END_UI frames=" + playFrames);
        rebuild();
    }

    private void togglePlay() {
        String[] list = currentList();
        if (playerIndex < 0 || playerIndex >= list.length) return;
        String name = list[playerIndex];
        if (isPhotoName(name)) return;
        if (playEnded || filePlayer == null || !filePlayer.isRunning()) {
            openPlayer(playerIndex);
            return;
        }
        playing = !playing;
        filePlayer.setPaused(!playing);
        rebuild();
    }

    // ---------- 播放器（整屏） ----------
    private void buildPlayer() {
        String[] list = currentList();
        if (list.length == 0) { playerIndex = -1; return; }
        int idx = Math.min(playerIndex, list.length - 1);
        String name = list[idx];
        int X = NAV_W, Y = 0, VW = W - NAV_W, VH = H;
        Color sub = color(170, 180, 196);

        int vx, vy, vw, vh;
        if (playFullscreen) {
            vx = 0; vy = 0; vw = W; vh = H;
            addRR(vx, vy, vw, vh, 0, screenBg());
        } else {
            vx = X; vy = Y; vw = VW; vh = VH;
            // 视频页保持直角满铺，避免底层圆角在画面上下露出小圆弧边
            addRR(vx, vy, vw, vh, 0, screenBg());
        }
        addMediaLayer(vx, vy, vw, vh, true);
        addShapeLayer(shapes.size()); // 视频之上再铺一层按钮/胶囊底色，避免全屏时被视频盖住
        int cx = vx + vw / 2, cy = vy + vh / 2;

        // 文件名/日期只在窗口模式右上角轻量显示，画面顶部不压水印
        if (!playFullscreen) {
            label("FileName", name, X + 32, Y + 22, 520, 34, 18, light(), 0, 1, FONT_BOLD);
            String ts = timestamp14(name);
            String date = ts.length() >= 8 ? ts.substring(0, 8).replaceFirst("(\\d{4})(\\d{2})(\\d{2})", "$1-$2-$3") : "";
            label("FileDate", date, X + VW - 32 - 180, Y + 22, 180, 34, 16, sub, 2);
        }

        if (playerIsPhoto) {
            if (photoLoading) label("PhotoHint", "正在读取照片…", vx, cy - 20, vw, 44, 24, sub, 1);
            else if (!playError.isEmpty()) label("PhotoHint", playError, vx, cy - 20, vw, 44, 24, red(), 1);
        } else {
            if (!playError.isEmpty()) {
                label("PlayHint", playError, vx, cy - 20, vw, 44, 24, red(), 1);
            } else if (!playing) {
                label("PlayIcon", playEnded ? "↻" : "▶", cx - 42, cy - 64, 84, 84, 34, light(), 1);
                String hint = playEnded ? "播放完成 · 点此重播" : "已暂停 · 点此继续";
                label("PlayHint", hint, vx, cy + 50, vw, 34, 22, sub, 1);
                addClickable("PlayCenter", "", cx - 70, cy - 82, 140, 140, 20, light(), 1, this::togglePlay);
            } else if (playFrame == null) {
                playLoadingLabel = label("PlayHint", "正在加载录像…", vx, cy - 20, vw, 44, 24, sub, 1);
            }

            int px = vx + 30, pw = vw - 60, py = vy + vh - 150;
            addProgressLayer(px, py, pw, 8);
            int shownSec = Math.min(playTotalSec, playFrames / dvr.fileFps());
            lastClockText = fmtClock(shownSec) + " / " + fmtClock(playTotalSec);
            playClockLabel = label("Clock", lastClockText, px, py + 14, 320, 30, 18, light(), 0);
            String q = (resolution == null || "—".equals(resolution) ? "1440P" : resolution) + " · " + dvr.fileFps() + "fps";
            label("Quality", q, px + pw - 200, py + 14, 200, 30, 16, sub, 2);
        }

        int cb = vy + vh - 84, bh = 54;
        // 控制条统一为一套主题：次要按钮随日/夜使用中性底+主题前景，主按钮统一用强调色
        Color navBg = day ? tileHi() : color(52, 54, 58);
        Color navFg = day ? fg() : light();
        // 返回固定在控制条最左侧，随后依次为上一段 / 播放 / 下一段 / 全屏
        int prevW = 120, playW = 140, nextW = 120, backW = 120, fsW = 140, cGap = 8;
        int totalW = backW + prevW + playW + nextW + fsW + cGap * 4;
        int ctrlX = vx + vw - 28 - totalW;

        int backX = ctrlX;
        addRR(backX, cb, backW, bh, 27, navBg);
        addClickable("BackHit", "← 返回", backX, cb, backW, bh, 18, navFg, 1, () -> {
            stopPlayback();
            playerIndex = -1;
            rebuild();
        }, FONT, 4, 16, 28);
        int prevX = backX + backW + cGap;
        addRR(prevX, cb, prevW, bh, 27, navBg);
        addClickable("PrevClip", playerIsPhoto ? "上一张" : "上一段", prevX, cb, prevW, bh, 18, navFg, 1, () -> openPlayer(idx - 1), FONT, 4, 16, 28);
        int playX = prevX + prevW + cGap;
        if (playerIsPhoto) {
            addRR(playX, cb, playW, bh, 27, navBg);
            addClickable("ReloadPhoto", "刷新", playX, cb, playW, bh, 19, navFg, 1, () -> {
                if (playerIndex < 0) return;
                String[] l = currentList();
                if (playerIndex < l.length && isPhotoName(l[playerIndex])) {
                    stopPlayback();
                    playerIsPhoto = true;
                    photoLoading = true;
                    rebuild();
                    startPhotoLoad(l[playerIndex]);
                }
            }, FONT_BOLD, 4, 16, 28);
        } else {
            String playLabel = playEnded ? "重播" : (playing ? "暂停" : "播放");
            addRR(playX, cb, playW, bh, 27, navBg);
            addClickable("Play", playLabel, playX, cb, playW, bh, 19, navFg, 1, this::togglePlay, FONT_BOLD, 4, 16, 28);
        }
        int nextX = playX + playW + cGap;
        addRR(nextX, cb, nextW, bh, 27, navBg);
        addClickable("NextClip", playerIsPhoto ? "下一张" : "下一段", nextX, cb, nextW, bh, 18, navFg, 1, () -> openPlayer(idx + 1), FONT, 4, 16, 28);
        int fsX = nextX + nextW + cGap;
        addRR(fsX, cb, fsW, bh, 27, navBg);
        addClickable("Fullscreen", playFullscreen ? "退出全屏" : "全屏", fsX, cb, fsW, bh, 19, navFg, 1, () -> {
            playFullscreen = !playFullscreen;
            rebuild();
        }, FONT_BOLD, 4, 16, 28);
    }

    // ---------- 设置 ----------
private void buildSettings() {
        // 设置卡片直接铺在浅蓝色页面底上，不再套外层大卡片框
        int X = NAV_W + 20, Y = 16, VW = W - NAV_W - 40, VH = H - 32;
        int pad = 24, gap = 16, statusH = 132;
        int colW = (VW - pad * 2 - gap) / 2;
        int colTop = Y + pad;
        int colH = VH - pad * 2 - statusH - gap;
        int lx = X + pad, rx = lx + colW + gap;

        addSoftShadow(lx, colTop, colW, colH, 16, 8, day ? 0.10 : 0.26);
        addCardBox(lx, colTop, colW, colH, 16);
        addSoftShadow(rx, colTop, colW, colH, 16, 8, day ? 0.10 : 0.26);
        addCardBox(rx, colTop, colW, colH, 16);
        label("SetLeftHead", "录像设置", lx + 26, colTop + 14, colW - 52, 36, 22, muted2(), 0, 1, FONT_BOLD);
        label("SetRightHead", "辅助设置", rx + 26, colTop + 14, colW - 52, 36, 22, muted2(), 0, 1, FONT_BOLD);

        // 设置项来自适配器 schema；日间模式是 HMI 页面本地主题开关，不属于记录仪设置。
        final List<DvrAdapter.SettingItem> items = new ArrayList<DvrAdapter.SettingItem>(settings.items);
        items.add(new DvrAdapter.SettingItem("__day", "日间模式", "toggle",
                day ? "on" : "off", "页面日间/夜间主题", null));
        items.add(new DvrAdapter.SettingItem("__autoconnect", "直接连接", "toggle",
                autoConnect ? "on" : "off", "点击连接后跳过确认弹窗，直接全自动连接", null));

        int leftCount = Math.min(4, (items.size() + 1) / 2);
        int rightCount = items.size() - leftCount;
        int maxRows = Math.max(1, Math.max(leftCount, rightCount + 1));
        int rowH = Math.min(80, (colH - 58 - 8) / maxRows);
        int rowTop = colTop + 58;

        addRR(lx + 26, rowTop - 4, colW - 52, 1, 0, divider());
        addRR(rx + 26, rowTop - 4, colW - 52, 1, 0, divider());
        for (int i = 0; i < leftCount; i++) {
            drawSettingRow(items.get(i), "SetL" + i, lx, rowTop + i * rowH, colW, rowH);
            if (i < leftCount - 1) addRR(lx + 26, rowTop + (i + 1) * rowH - 1, colW - 52, 1, 0, divider());
        }
        for (int i = 0; i < rightCount; i++) {
            drawSettingRow(items.get(leftCount + i), "SetR" + i, rx, rowTop + i * rowH, colW, rowH);
            if (i < rightCount - 1) addRR(rx + 26, rowTop + (i + 1) * rowH - 1, colW - 52, 1, 0, divider());
        }

        int statusY = rowTop + rightCount * rowH;
        if (rightCount > 0) addRR(rx + 26, statusY - 1, colW - 52, 1, 0, divider());
        label("SetInfoL", "设备状态", rx + 26, statusY, colW - 200, rowH, 25, fg(), 0);
        addCircle(rx + colW - 26 - 88, statusY + rowH / 2, 5, connected ? green() : muted2());
        label("SetInfoV", connected ? "正常" : "未连接", rx + colW - 26 - 76, statusY, 76, rowH, 22, muted(), 0);

        // 底部存储卡信息条：左侧图标 + 标题/已用空间，底部细分隔线下放设备与版本信息
        int sy = Y + VH - pad - statusH;
        int sx = X + pad;
        int sw = VW - pad * 2;
        addSoftShadow(sx, sy, sw, statusH, 16, 8, day ? 0.10 : 0.26);
        addCardBox(sx, sy, sw, statusH, 16);
        int ix = sx + 26, iy = sy + 20;
        addRR(ix, iy, 58, 58, 14, iconTile());
        Color iconColor = muted2();
        addRR(ix + 14, iy + 10, 30, 38, 6, iconColor);
        addRR(ix + 19, iy + 15, 14, 5, 2, iconTile());
        addCircle(ix + 21, iy + 39, 2, iconTile());
        addRR(ix + 26, iy + 37, 12, 4, 2, iconTile());

        int tx = ix + 58 + 16;
        label("InfoHead", "存储卡", tx, sy + 16, 200, 24, 19, muted2(), 0, 1, FONT_BOLD);
        boolean hasStore = connected && sdCapacityKb > 0;
        label("Info1", hasStore ? "已用 " + storageSummary() : (connected ? "未检测到存储卡" : "未连接记录仪"),
                tx, sy + 42, Math.max(240, sw - (tx - sx) - 26), 38, 28, hasStore ? fg() : muted2(), 0, 1, FONT_BOLD);
        addRR(sx + 26, sy + 88, sw - 52, 1, 0, divider());
        String model = deviceModel == null || deviceModel.isEmpty() ? "—" : deviceModel;
        String firmware = deviceVersion == null || deviceVersion.isEmpty() ? "—" : deviceVersion;
        label("Info3", "设备型号 " + model + " · 记录仪固件 " + firmware,
                sx + 26, sy + 100, 620, 24, 18, muted2(), 0);
        label("Info4", "Build " + BUILD_DATE + " · 版本 " + BUILD_TAG,
                sx + sw - 560, sy + 100, 534, 24, 18, muted2(), 2);
    }

    private void drawSettingRow(final DvrAdapter.SettingItem item, String id, int cx, int ry, int cardW, int rowH) {
        if (item.isToggle()) {
            final boolean on = "on".equalsIgnoreCase(item.value);
            label(id + "L", item.label, cx + 26, ry, cardW - 190, rowH, 25, fg(), 0);
            drawToggle(cx + cardW - 26 - 70, ry + rowH / 2 - 18, on, () -> {
                if ("__day".equals(item.key)) {
                    day = !day;
                } else if ("__autoconnect".equals(item.key)) {
                    autoConnect = !autoConnect;
                    saveUiPrefs();
                } else {
                    item.value = on ? "off" : "on";
                    final String v = item.value;
                    if (connected) NET.execute(() -> dvr.saveSetting(item.key, v));
                }
                rebuild();
            }, id + "T", cx + 26, ry, cardW - 52, rowH);
        } else if (item.isChoice()) {
            label(id + "L", item.label, cx + 26, ry, cardW - 240, rowH, 25, fg(), 0);
            drawChoice(id + "V", item.displayValue() + "  ›", cx + cardW - 26 - 196,
                    ry + rowH / 2 - 23, 196, 46, () -> {
                        overlayChoiceKey = item.key;
                        rebuild();
                    });
        }
    }

    private void drawToggle(int x, int y, boolean on, Runnable action, String id, int hx, int hy, int hw, int hh) {
        addRR(x, y, 70, 36, 18, on ? accent() : track());
        addCircle(on ? x + 52 : x + 18, y + 18, 13, on ? accentFg() : muted());
        addClickable(id, "", hx, hy, hw, hh, 20, fg(), 1, action);
    }

    private void drawChoice(String id, String caption, int x, int y, int w, int h, Runnable action) {
        addSoftShadow(x, y, w, h, h / 2, 4, day ? 0.08 : 0.22);
        addCardBox(x, y, w, h, h / 2);
        addClickable(id, caption, x, y, w, h, 22, fg(), 1, action);
    }

    private static String cycle(String cur, String[] opts) {
        for (int i = 0; i < opts.length; i++) if (opts[i].equals(cur)) return opts[(i + 1) % opts.length];
        return opts[0];
    }

    // 连接确认弹窗：与新版卡片风格一致（大圆角 + 胶囊按钮）
    private void buildConnectPopup() {
        int bw = 620, bh = 336;
        int bx = (W - bw) / 2, by = (H - bh) / 2;
        addRR(bx, by, bw, bh, 34, card());
        addRR(bx + 30, by + 30, 44, 44, 22, accent());
        addCircle(bx + 52, by + 52, 6, accentFg());
        label("ConnTitle", "连接记录仪", bx + 88, by + 28, bw - 120, 48, 28, fg(), 0, 1, FONT_HEAD);
        label("ConnLine1", "将使用车机无线客户端连接记录仪热点：", bx + 32, by + 96, bw - 64, 28, 19, muted(), 0);
        addRR(bx + 32, by + 130, bw - 64, 54, 20, tile());
        label("ConnSsid", ssidText(), bx + 52, by + 130, bw - 104, 54, 22, day ? accentDark() : accent(), 0, 1, FONT_BOLD);
        label("ConnLine2", "不会关闭车机热点，也不会自动切换网络。", bx + 32, by + 198, bw - 64, 26, 17, muted2(), 0);
        label("ConnLine3", "连接期间车机 2.4G 热点可能短暂波动。", bx + 32, by + 228, bw - 64, 26, 17, muted2(), 0);
        int btnY = by + bh - 70, btnW = 152, btnH = 48;
        addRR(bx + bw - 32 - btnW, btnY, btnW, btnH, 24, tile());
        addClickable("ConnCancel", "取消", bx + bw - 32 - btnW, btnY, btnW, btnH, 19, fg(), 1, () -> {
            overlayConnect = false;
            rebuild();
        });
        addRR(bx + bw - 32 - btnW * 2 - 12, btnY, btnW, btnH, 24, accent());
        addClickable("ConnOk", "连接", bx + bw - 32 - btnW * 2 - 12, btnY, btnW, btnH, 19, accentFg(), 1,
                this::confirmConnect, FONT_BOLD);
    }

private void buildChoicePopup() {
        final DvrAdapter.SettingItem item = settings.find(overlayChoiceKey);
        if (item == null || item.options.isEmpty()) {
            overlayChoiceKey = null;
            rebuild();
            return;
        }
        int n = item.options.size();
        int bw = 480, bh = 104 + n * 66 + 66;
        int bx = (W - bw) / 2, by = (H - bh) / 2;
        addRR(bx, by, bw, bh, 34, card());
        label("PopupTitle", item.label, bx + 30, by + 22, bw - 60, 40, 26, fg(), 0, 1, FONT_HEAD);
        label("PopupSub", item.hint.isEmpty() ? "请选择" : item.hint, bx + 30, by + 62, bw - 60, 24, 16, muted2(), 0);
        for (int i = 0; i < n; i++) {
            final DvrAdapter.Option opt = item.options.get(i);
            int oy = by + 104 + i * 66;
            boolean sel = opt.value.equals(item.value);
            addRR(bx + 30, oy, bw - 60, 52, 26, sel ? accent() : tile());
            addClickable("Opt" + i, opt.label + (sel ? "  · 当前" : ""), bx + 30, oy, bw - 60, 52, 19,
                    sel ? accentFg() : fg(), 1, () -> {
                        item.value = opt.value;
                        overlayChoiceKey = null;
                        if ("resolution".equals(item.key)) resolution = item.displayValue();
                        if (connected && !"__day".equals(item.key)) NET.execute(() -> dvr.saveSetting(item.key, opt.value));
                        rebuild();
                    }, sel ? FONT_BOLD : FONT);
        }
        addRR(bx + bw - 30 - 104, by + bh - 54, 104, 42, 21, tile());
        addClickable("PopupCancel", "取消", bx + bw - 30 - 104, by + bh - 54, 104, 42, 21, fg(), 1, () -> {
            overlayChoiceKey = null; rebuild();
        });
    }

    // ====================== 形状层（与 VW HUB 同款粗条带圆角绘制） ======================

    private static final class Shape {
        final int kind; // 0 = 圆角矩形, 1 = 圆, 2 = 电源图标, 3 = 软光晕位图
        final int x, y, w, h, r, cr, cg, cb;
        final byte[] pixels;
        final int pw, ph;
        Shape(int kind, int x, int y, int w, int h, int r, Color c) {
            this.kind = kind; this.x = x; this.y = y; this.w = w; this.h = h; this.r = r;
            this.cr = Math.max(0, Math.min(255, c.getDayColor().getRed()));
            this.cg = Math.max(0, Math.min(255, c.getDayColor().getGreen()));
            this.cb = Math.max(0, Math.min(255, c.getDayColor().getBlue()));
            this.pixels = null; this.pw = 0; this.ph = 0;
        }
        Shape(int x, int y, int w, int h, int pw, int ph, byte[] pixels) {
            this.kind = 3; this.x = x; this.y = y; this.w = w; this.h = h; this.r = 0;
            this.cr = 0; this.cg = 0; this.cb = 0;
            this.pw = pw; this.ph = ph; this.pixels = pixels;
        }
        Shape(int x, int y, int w, int h, int pw, int ph, byte[] pixels, boolean scaled) {
            this.kind = scaled ? 4 : 3; this.x = x; this.y = y; this.w = w; this.h = h; this.r = 0;
            this.cr = 0; this.cg = 0; this.cb = 0;
            this.pw = pw; this.ph = ph; this.pixels = pixels;
        }
    }

    private void addRR(int x, int y, int w, int h, int r, Color color) {
        shapes.add(new Shape(0, x, y, w, h, r, color));
    }

    /** 给卡片/按钮底部加一层柔和外阴影，先画阴影再画控件本体。 */
    private void addSoftShadow(int x, int y, int w, int h, int r, int size, double maxA) {
        if (size <= 0 || w <= 0 || h <= 0) return;
        int sw = w + size * 2, sh = h + size * 2;
        byte[] px = new byte[sw * sh * 4];
        double cx = w / 2.0, cy = h / 2.0;
        double rr = Math.min(r, Math.min(w, h) / 2.0);
        for (int yy = 0; yy < sh; yy++) {
            double py = (yy - size + 2) + 0.5;
            double qy = Math.abs(py - cy) - (h / 2.0 - rr);
            for (int xx = 0; xx < sw; xx++) {
                double pxx = (xx - size) + 0.5;
                double qx = Math.abs(pxx - cx) - (w / 2.0 - rr);
                double ax = Math.max(qx, 0), ay = Math.max(qy, 0);
                double dist = Math.sqrt(ax * ax + ay * ay) + Math.min(Math.max(qx, qy), 0) - rr;
                double a;
                if (dist <= 0) a = maxA;
                else if (dist >= size) continue;
                else {
                    double u = 1.0 - dist / size;
                    a = maxA * u * u;
                }
                int ai = (int) Math.round(255.0 * Math.max(0.0, Math.min(0.85, a)));
                if (ai <= 0) continue;
                px[(yy * sw + xx) * 4 + 3] = (byte) ai;
            }
        }
        shapes.add(new Shape(x - size, y - size + 2, sw, sh, sw, sh, px));
    }

    private void addShadowedTileBox(int x, int y, int w, int h, int r) {
        addSoftShadow(x, y, w, h, r, 6, day ? 0.09 : 0.24);
        addTileBox(x, y, w, h, r);
    }

    /** 半透明圆角小标签底（缩略图上的“▶ 录像”角标）。 */
    private void addAlphaRR(int x, int y, int w, int h, int r, int cr, int cg, int cb, int alpha) {
        if (w <= 0 || h <= 0) return;
        byte[] px = new byte[w * h * 4];
        double rad = Math.min(r, Math.min(w, h) / 2.0);
        double cx = w / 2.0, cy = h / 2.0;
        for (int yy = 0; yy < h; yy++) {
            double qy = Math.abs(yy + 0.5 - cy) - (h / 2.0 - rad);
            for (int xx = 0; xx < w; xx++) {
                double qx = Math.abs(xx + 0.5 - cx) - (w / 2.0 - rad);
                double ax = Math.max(qx, 0), ay = Math.max(qy, 0);
                double dist = Math.sqrt(ax * ax + ay * ay) + Math.min(Math.max(qx, qy), 0) - rad;
                double cov = Math.max(0.0, Math.min(1.0, 0.5 - dist));
                if (cov <= 0) continue;
                int p = (yy * w + xx) * 4;
                px[p] = (byte) cr; px[p + 1] = (byte) cg; px[p + 2] = (byte) cb;
                px[p + 3] = (byte) Math.round(alpha * cov);
            }
        }
        shapes.add(new Shape(x, y, w, h, w, h, px));
    }

    private void addCircle(int cx, int cy, int radius, Color color) {
        shapes.add(new Shape(1, cx - radius, cy - radius, radius * 2, radius * 2, radius, color));
    }

    /** 未连接页的虚拟道路底图：渐变天空 + 透视路面 + 中线；按 2 倍像素生成，交给 GPU 缩放抗锯齿。 */
    private void addSceneBackground(int x, int y, int w, int h, boolean night) {
        byte[] px = scenePixels(w, h, night);
        shapes.add(new Shape(x, y, w, h, w * SCENE_SS, h * SCENE_SS, px));
    }

    private static synchronized byte[] scenePixels(int w, int h, boolean night) {
        byte[] cached = night ? sceneNightPixels : sceneDayPixels;
        int sw = w * SCENE_SS, sh = h * SCENE_SS;
        if (cached != null && cached.length == sw * sh * 4) return cached;
        int topR, topG, topB, botR, botG, botB, roadR, roadG, roadB, lineR, lineG, lineB;
        if (night) {
            topR = 20; topG = 30; topB = 48;
            botR = 68; botG = 88; botB = 114;
            roadR = 36; roadG = 44; roadB = 56;
            lineR = 196; lineG = 178; lineB = 126;
        } else {
            topR = 52; topG = 70; topB = 86;
            botR = 120; botG = 120; botB = 120;
            roadR = 72; roadG = 78; roadB = 84;
            lineR = 205; lineG = 190; lineB = 140;
        }
        byte[] px = new byte[sw * sh * 4];
        double roadTop = sh * 0.54;
        double lineTop = sh * 0.56;
        double centerX = sw * 0.5;
        int idx = 0;
        for (int yy = 0; yy < sh; yy++) {
            double t = yy / (double) (sh - 1);
            int br = (int) (topR + (botR - topR) * t);
            int bg = (int) (topG + (botG - topG) * t);
            int bb = (int) (topB + (botB - topB) * t);
            double roadHalf = yy >= roadTop
                    ? sw * (0.06 + 0.30 * ((yy - roadTop) / Math.max(1.0, sh - roadTop))) : -1;
            double lineHalf = yy >= lineTop
                    ? sw * (0.005 + 0.010 * ((yy - lineTop) / Math.max(1.0, sh - lineTop))) : -1;
            for (int xx = 0; xx < sw; xx++) {
                int r = br, g = bg, b = bb;
                double dx = Math.abs(xx + 0.5 - centerX);
                if (roadHalf > 0) {
                    double cov = clamp01(roadHalf - dx + 0.5);
                    if (cov > 0) {
                        r = (int) Math.round(br + (roadR - br) * cov);
                        g = (int) Math.round(bg + (roadG - bg) * cov);
                        b = (int) Math.round(bb + (roadB - bb) * cov);
                    }
                }
                if (lineHalf > 0) {
                    double cov = clamp01(lineHalf - dx + 0.5);
                    if (cov > 0) {
                        r = (int) Math.round(r + (lineR - r) * cov);
                        g = (int) Math.round(g + (lineG - g) * cov);
                        b = (int) Math.round(b + (lineB - b) * cov);
                    }
                }
                px[idx++] = (byte) r;
                px[idx++] = (byte) g;
                px[idx++] = (byte) b;
                px[idx++] = (byte) 255;
            }
        }
        if (night) sceneNightPixels = px; else sceneDayPixels = px;
        return px;
    }

    private static double clamp01(double v) {
        return v < 0 ? 0 : (v > 1 ? 1 : v);
    }

    private static final class ShapeLayerUI implements WidgetUI {
        private final List<Shape> shapes;
        private final int fromIndex;
        private final RoundRectCache roundCache;
        private WidgetModel widget;
        private RectangleDrawable rect;
        private DrawableManager lastManager;
        private java.util.IdentityHashMap<Shape, ImageDrawable> bitmaps;
        private static final java.util.concurrent.atomic.AtomicLong GLOW_IMAGE_ID =
                new java.util.concurrent.atomic.AtomicLong(1_100_000_000L
                        + (Math.abs(System.nanoTime() ^ (long) (Math.random() * 1_000_000_000L)) % 600_000_000L));

        ShapeLayerUI(List<Shape> shapes, int fromIndex, RoundRectCache roundCache) {
            this.shapes = shapes;
            this.fromIndex = Math.max(0, fromIndex);
            this.roundCache = roundCache;
        }
        public void init() {}
        public void deInit() {
            try { if (rect != null) rect.dispose(); } catch (Throwable ignored) {}
            if (bitmaps != null) {
                for (ImageDrawable img : bitmaps.values()) {
                    try { if (img != null) img.dispose(); } catch (Throwable ignored) {}
                }
                bitmaps.clear();
                bitmaps = null;
            }
            rect = null;
        }
        public WidgetModel getWidget() { return widget; }
        public void setWidget(WidgetModel widget) { this.widget = widget; }

        private void fill(int x, int y, int w, int h, Color4b col) throws Exception {
            if (w <= 0 || h <= 0) return;
            if (rect == null) rect = lastManager.createRectangleDrawable();
            rect.setColor(col);
            rect.set(x, y, w, h);
            rect.draw();
        }

        public void paint(Graphics3D g3d, de.vw.mib.widgets.models.ViewModel viewModel, WidgetModel w,
                          Rectangle clip, Rectangle bounds, boolean enabled, float alpha, int mode) {
            if (shapes.isEmpty()) return;
            int ox = 0, oy = 0;
            DrawableManager dm = g3d.getDrawableManager();
            lastManager = dm;
            try { g3d.setBlendingEnabled(true); } catch (Throwable ignored) {}
            for (int si = fromIndex; si < shapes.size(); si++) {
                Shape s = shapes.get(si);
                try {
                    int x = ox + s.x, y = oy + s.y, sw = s.w, sh = s.h;
                    if (s.kind == 3 || s.kind == 4) {
                        if (s.pixels == null || s.pw <= 0 || s.ph <= 0) continue;
                        if (bitmaps == null) bitmaps = new java.util.IdentityHashMap<Shape, ImageDrawable>();
                        ImageDrawable img = bitmaps.get(s);
                        if (img == null) {
                            img = dm.createImageDrawable();
                            if (img == null) continue;
                            BufferImage bi = new BufferImage(GLOW_IMAGE_ID.getAndIncrement(),
                                    ByteBuffer.wrap(s.pixels), ImageFormat.COLOR_RGBA8, s.pw, s.ph);
                            img.setImage(bi);
                            img.setSourceX(0); img.setSourceY(0);
                            img.setSourceWidth(s.pw); img.setSourceHeight(s.ph);
                            img.setDestinationWidth(s.pw); img.setDestinationHeight(s.ph);
                            bitmaps.put(s, img);
                        }
                        img.setDestinationX(x);
                        img.setDestinationY(y);
                        if (s.kind == 4) {
                            img.setDestinationWidth(sw);
                            img.setDestinationHeight(sh);
                        }
                        img.draw();
                        continue;
                    }
                    Color4b col = new Color4b(s.cr, s.cg, s.cb, 255);
                    if (s.kind == 2) {
                        if (sw <= 0 || sh <= 0) continue;
                        roundCache.drawPower(dm, x, y, sw, sh, s.r, s.cr, s.cg, s.cb);
                        continue;
                    }
                    if (s.kind == 0) {
                        // 新版大圆角卡片（面板 34/视频区 48/胶囊按钮）直接交给圆角纹理渲染
                        int rad = Math.min(s.r, 64);
                        if (rad <= 0 || sw < 4 || sh < 4) { fill(x, y, sw, sh, col); continue; }
                        roundCache.draw(dm, x, y, sw, sh, rad, s.cr, s.cg, s.cb);
                        continue;
                    }
                    int r = Math.min(sw, sh) / 2;
                    if (r <= 0) { fill(x, y, sw, sh, col); continue; }
                    // 圆形（开关圆钮/状态点）同样用圆角纹理，天然抗锯齿
                    if (sw < 4 || sh < 4) { fill(x, y, sw, sh, col); continue; }
                    roundCache.draw(dm, x, y, sw, sh, r, s.cr, s.cg, s.cb);
                } catch (Throwable ignored) {}
            }
        }
    }

    private void addVideoLayer(int x, int y, int w, int h) { addVideoLayer(x, y, w, h, false); }

    private void addVideoLayer(int x, int y, int w, int h, boolean cover) {
        TextAreaParams params = geometry(new TextAreaParams(), 0, 0, W, H);
        params.font = new FontAttribs(FONT, 14);
        params.colorBackground = new Color(new Color4b(0, 0, 0, 0));
        params.colorForeground = new Color(new Color4b(0, 0, 0, 0));
        params.text = "";
        params.visualLineCount = 1;
        TextArea area = new TextArea();
        area.init((WidgetParams) params, "DvrPanel.Video", -1);
        area.setUI((WidgetUI) new VideoLayerUI(x, y, w, h, cover));
        children.add((WidgetModel) area);
    }

    private final class VideoLayerUI implements WidgetUI {
        private final int x, y, w, h;
        private final boolean cover;
        private WidgetModel widget;
        private ImageDrawable image;
        private boolean errLogged;

        VideoLayerUI(int x, int y, int w, int h, boolean cover) { this.x = x; this.y = y; this.w = w; this.h = h; this.cover = cover; }
        public void init() {}
        public void deInit() {
            try { if (image != null) image.dispose(); } catch (Throwable ignored) {}
            image = null;
        }
        public WidgetModel getWidget() { return widget; }
        public void setWidget(WidgetModel widget) { this.widget = widget; }

        public void paint(Graphics3D g3d, de.vw.mib.widgets.models.ViewModel viewModel, WidgetModel wm,
                          Rectangle clip, Rectangle bounds, boolean enabled, float alpha, int mode) {
            byte[] f;
            int fw, fh;
            synchronized (liveLock) {
                if (liveFrame == null || liveFrameSeq == 0) return;
                fw = liveFrameW;
                fh = liveFrameH;
                int need = fw * fh * 4;
                if (fw <= 0 || fh <= 0 || liveFrame.length < need) return;
                if (livePaintSeq != liveFrameSeq || livePaintBuf == null || livePaintBuf.length != need) {
                    // 4 帧环形缓冲：生产者立即复制、UI 再复制到独立槽位，给 GPU 留足消费时间，避免碎面
                    int slot = (livePaintPoolIdx++) & 3;
                    byte[] dst = livePaintPool[slot];
                    if (dst == null || dst.length != need) dst = new byte[need];
                    System.arraycopy(liveFrame, 0, dst, 0, need);
                    livePaintPool[slot] = dst;
                    livePaintBuf = dst;
                    livePaintSeq = liveFrameSeq;
                }
                f = livePaintBuf;
            }
            if (f == null || fw <= 0 || fh <= 0 || f.length < fw * fh * 4) return;
            try {
                if (image == null) {
                    DrawableManager dm = g3d.getDrawableManager();
                    image = dm.createImageDrawable();
                    if (image == null) return;
                }
                BufferImage bi = new BufferImage(LIVE_IMAGE_ID.getAndIncrement(), ByteBuffer.wrap(f),
                        ImageFormat.COLOR_RGBA8, fw, fh);
                image.setImage(bi);
                int sx = 0, sy = 0, sw = fw, sh = fh, dx, dy, dw, dh;
                if (cover) {
                    // 全屏预览：铺满整块区域，按目标比例居中裁掉少量边缘，避免黑边
                    double da = w / (double) h, sa = fw / (double) fh;
                    if (sa > da) {
                        // 左右裁切时居中
                        sw = Math.max(1, (int) Math.round(fh * da));
                        sx = (fw - sw) / 2;
                    } else {
                        // 上下裁切时优先裁上面，底部对齐保留记录仪时间水印
                        sh = Math.max(1, (int) Math.round(fw / da));
                        sy = fh - sh;
                    }
                    dx = x; dy = y; dw = w; dh = h;
                } else {
                    dw = w; dh = w * fh / fw;
                    if (dh > h) { dh = h; dw = h * fw / fh; }
                    dx = x + (w - dw) / 2; dy = y + (h - dh) / 2;
                }
                image.setSourceX(sx);
                image.setSourceY(sy);
                image.setSourceWidth(sw);
                image.setSourceHeight(sh);
                image.setDestinationX(dx);
                image.setDestinationY(dy);
                image.setDestinationWidth(dw);
                image.setDestinationHeight(dh);
                try { g3d.setBlendingEnabled(true); } catch (Throwable ignored) {}
                image.draw();
                // 必须保持混合开启：后续文字使用带透明通道的字形纹理，关掉混合会把文字渲染成白色方块
                try { g3d.setBlendingEnabled(true); } catch (Throwable ignored) {}
                livePaints++;
                long now = System.nanoTime();
                if (now - liveLastPaintLog > 5_000_000_000L) {
                    liveLastPaintLog = now;
                    DvrAgent.log("LIVE_PAINT_COUNT frames=" + livePaints + " dst=" + dw + "x" + dh);
                }
            } catch (Throwable error) {
                if (!errLogged) {
                    errLogged = true;
                    DvrAgent.log("LIVE_IMG_ERR " + error);
                }
            }
        }
    }

    private void addMediaLayer(int x, int y, int w, int h) { addMediaLayer(x, y, w, h, false); }

    private void addMediaLayer(int x, int y, int w, int h, boolean cover) {
        TextAreaParams params = geometry(new TextAreaParams(), 0, 0, W, H);
        params.font = new FontAttribs(FONT, 14);
        params.colorBackground = new Color(new Color4b(0, 0, 0, 0));
        params.colorForeground = new Color(new Color4b(0, 0, 0, 0));
        params.text = "";
        params.visualLineCount = 1;
        TextArea area = new TextArea();
        area.init((WidgetParams) params, "DvrPanel.Media", -1);
        area.setUI((WidgetUI) new MediaLayerUI(x, y, w, h, cover));
        children.add((WidgetModel) area);
    }

    private final class MediaLayerUI implements WidgetUI {
        private final int x, y, w, h;
        private final boolean cover;
        private WidgetModel widget;
        private ImageDrawable image;
        private RoundRectCache roundCache;
        private boolean errLogged;

        MediaLayerUI(int x, int y, int w, int h, boolean cover) { this.x = x; this.y = y; this.w = w; this.h = h; this.cover = cover; }
        public void init() {}
        public void deInit() {
            try { if (image != null) image.dispose(); } catch (Throwable ignored) {}
            image = null;
            roundCache = null;
        }
        public WidgetModel getWidget() { return widget; }
        public void setWidget(WidgetModel widget) { this.widget = widget; }

        public void paint(Graphics3D g3d, de.vw.mib.widgets.models.ViewModel viewModel, WidgetModel wm,
                          Rectangle clip, Rectangle bounds, boolean enabled, float alpha, int mode) {
            try {
                try { g3d.setBlendingEnabled(true); } catch (Throwable ignored) {}
                DrawableManager dm = g3d.getDrawableManager();
                byte[] f = playerIsPhoto ? photoFrame : playFrame;
                int fw = playerIsPhoto ? photoFrameW : playFrameW;
                int fh = playerIsPhoto ? photoFrameH : playFrameH;
                if (f != null && fw > 0 && fh > 0 && f.length >= fw * fh * 4) {
                    if (image == null) {
                        image = dm.createImageDrawable();
                        if (image == null) return;
                    }
                    BufferImage bi = new BufferImage(LIVE_IMAGE_ID.getAndIncrement(), ByteBuffer.wrap(f),
                            ImageFormat.COLOR_RGBA8, fw, fh);
                    image.setImage(bi);
                    int sx = 0, sy = 0, sw = fw, sh = fh, dx, dy, dw, dh;
                    if (cover) {
                        // 全屏：铺满整块区域，按目标比例居中裁掉极少量边缘，避免黑边
                        double da = w / (double) h, sa = fw / (double) fh;
                        if (sa > da) {
                            sw = Math.max(1, (int) Math.round(fh * da));
                            sx = (fw - sw) / 2;
                        } else {
                            sh = Math.max(1, (int) Math.round(fw / da));
                            sy = playerIsPhoto ? (fh - sh) / 2 : (fh - sh);
                        }
                        dx = x; dy = y; dw = w; dh = h;
                    } else {
                        dw = w; dh = w * fh / fw;
                        if (dh > h) { dh = h; dw = h * fw / fh; }
                        dx = x + (w - dw) / 2; dy = y + (h - dh) / 2;
                    }
                    image.setSourceX(sx);
                    image.setSourceY(sy);
                    image.setSourceWidth(sw);
                    image.setSourceHeight(sh);
                    image.setDestinationX(dx);
                    image.setDestinationY(dy);
                    image.setDestinationWidth(dw);
                    image.setDestinationHeight(dh);
                    image.draw();
                    try { g3d.setBlendingEnabled(true); } catch (Throwable ignored) {}
                }
                if (!playerIsPhoto && !playing && playError.isEmpty() && playFrame != null) {
                    if (roundCache == null) roundCache = DvrPage.this.roundCache();
                    int rr = 42, cx = x + w / 2, cy = y + h / 2;
                    roundCache.draw(dm, cx - rr, cy - rr - 12, rr * 2, rr * 2, rr, 26, 26, 26);
                }
                try { g3d.setBlendingEnabled(true); } catch (Throwable ignored) {}
            } catch (Throwable error) {
                if (!errLogged) {
                    errLogged = true;
                    DvrAgent.log("MEDIA_IMG_ERR " + error);
                }
            }
        }
    }

    private void addProgressLayer(int px, int py, int pw, int ph) {
        TextAreaParams params = geometry(new TextAreaParams(), 0, 0, W, H);
        params.font = new FontAttribs(FONT, 14);
        params.colorBackground = new Color(new Color4b(0, 0, 0, 0));
        params.colorForeground = new Color(new Color4b(0, 0, 0, 0));
        params.text = "";
        params.visualLineCount = 1;
        TextArea area = new TextArea();
        area.init((WidgetParams) params, "DvrPanel.Progress", -1);
        area.setUI((WidgetUI) new ProgressLayerUI(px, py, pw, ph));
        children.add((WidgetModel) area);
    }

    private final class ProgressLayerUI implements WidgetUI {
        private final int px, py, pw, ph;
        private WidgetModel widget;
        private RoundRectCache roundCache;

        ProgressLayerUI(int px, int py, int pw, int ph) { this.px = px; this.py = py; this.pw = pw; this.ph = ph; }
        public void init() {}
        public void deInit() {
            roundCache = null;
        }
        public WidgetModel getWidget() { return widget; }
        public void setWidget(WidgetModel widget) { this.widget = widget; }

        public void paint(Graphics3D g3d, de.vw.mib.widgets.models.ViewModel viewModel, WidgetModel wm,
                          Rectangle clip, Rectangle bounds, boolean enabled, float alpha, int mode) {
            try {
                try { g3d.setBlendingEnabled(true); } catch (Throwable ignored) {}
                if (roundCache == null) roundCache = DvrPage.this.roundCache();
                DrawableManager dm = g3d.getDrawableManager();
                int tr = day ? 190 : 70, tg = day ? 198 : 80, tb = day ? 212 : 100;
                roundCache.draw(dm, px, py, pw, ph, ph / 2, tr, tg, tb);
                int fill = Math.max(ph, pw * playPercent / 100);
                roundCache.draw(dm, px, py, fill, ph, ph / 2, (accentRgb >> 16) & 255, (accentRgb >> 8) & 255, accentRgb & 255);
                int kx = Math.max(px, Math.min(px + pw - 18, px + fill - 9));
                roundCache.draw(dm, kx, py - 5, 18, 18, 9, (accentRgb >> 16) & 255, (accentRgb >> 8) & 255, accentRgb & 255);
                try { g3d.setBlendingEnabled(true); } catch (Throwable ignored) {}
            } catch (Throwable ignored) {}
        }
    }

    private void addShapeLayer() { addShapeLayer(0); }

    private void addShapeLayer(int fromIndex) {
        TextAreaParams params = geometry(new TextAreaParams(), 0, 0, W, H);
        params.font = new FontAttribs(FONT, 14);
        params.colorBackground = new Color(new Color4b(0, 0, 0, 0));
        params.colorForeground = new Color(new Color4b(0, 0, 0, 0));
        params.text = "";
        params.visualLineCount = 1;
        TextArea area = new TextArea();
        area.init((WidgetParams) params, "DvrPanel.Shapes", -1);
        area.setUI((WidgetUI) new ShapeLayerUI(shapes, fromIndex, roundCache()));
        children.add((WidgetModel) area);
    }

    // ====================== 控件工厂 ======================

    private void addClickable(String id, String caption, int x, int y, int w, int h, int size, Color color, int align, Runnable action) {
        addClickable(id, caption, x, y, w, h, size, color, align, action, FONT);
    }

    private void addClickable(String id, String caption, int x, int y, int w, int h, int size, Color color, int align, Runnable action, String font) {
        addClickable(id, caption, x, y, w, h, size, color, align, action, font, 0, 0, 0);
    }

    private void addClickable(String id, String caption, int x, int y, int w, int h, int size, Color color, int align, Runnable action, String font,
                              int padX, int padTop, int padBottom) {
        ButtonParams params = geometry(new ButtonParams(), x - padX, y - padTop, w + padX * 2, h + padTop + padBottom);
        params.interactive = true;
        params.eventSender = "DvrPanel." + id;
        params.colorsBackground = colors(color(0, 0, 0), color(0, 0, 0));
        Button button = new Button();
        button.init((WidgetParams) params, "DvrPanel." + id, -1);
        button.setUI((WidgetUI) new ButtonUI());
        DefaultPushButtonController controller = new DefaultPushButtonController() {
            public boolean consumeTouchEvent(TouchEvent touchEvent) {
                if (touchEvent.getType() == TouchEvent.PRESS) {
                    try { playFeedbackToneTap(); } catch (Throwable ignored) {}
                }
                return super.consumeTouchEvent(touchEvent);
            }
        };
        button.setController((WidgetController) controller);
        controller.addOutEventListener((OutEventListener) new OutEventAdapter() {
            public void outHMIEventFired(String event) {
                if ("released".equals(event) || event.endsWith(".released")) {
                    long a0 = System.nanoTime();
                    try {
                        action.run();
                    } catch (Throwable error) {
                        DvrAgent.log("ACTION_ERROR " + error);
                    } finally {
                        long ms = (System.nanoTime() - a0) / 1_000_000L;
                        if (ms >= 30) DvrAgent.log("DVA_ACTION_MS id=" + id + " ms=" + ms);
                    }
                }
            }
        });
        children.add((WidgetModel) button);
        if (caption != null && !caption.isEmpty()) {
            TextArea label = label(id + "Label", caption, x, y, w, h, size, color, align, 1, font);
            label.set_alignmentHorizontal(align);
            children.add((WidgetModel) label);
        }
    }

    private TextArea label(String name, String text, int x, int y, int w, int h, int size, Color color, int align) {
        return label(name, text, x, y, w, h, size, color, align, 1, FONT);
    }

    private TextArea label(String name, String text, int x, int y, int w, int h, int size, Color color, int align, int lines) {
        return label(name, text, x, y, w, h, size, color, align, lines, FONT);
    }

    private TextArea label(String name, String text, int x, int y, int w, int h, int size, Color color, int align, int lines, String font) {
        int px = Math.max(12, Math.round(size * 1.28f));
        // 放大字号后部分原本贴着字高的文本控件高度不足，HMI TextArea 会直接不绘制文字；
        // 以原中心为基准把控件高度撑到字号的 1.35 倍，避免文字被裁掉，同层文字不叠。
        int hh = Math.max(h, (int) Math.ceil(px * 1.35f));
        int yy = y - (hh - h) / 2;
        TextAreaParams params = geometry(new TextAreaParams(), x, yy, w, hh);
        params.font = new FontAttribs(font, px);
        params.colorBackground = new Color(new Color4b(0, 0, 0, 0));
        params.colorForeground = color;
        params.text = text;
        params.alignmentHorizontal = align;
        params.alignmentVertical = 1;
        params.visualLineCount = Math.max(1, lines);
        TextArea area = new TextArea();
        area.init((WidgetParams) params, "DvrPanel." + name, -1);
        area.setUI((WidgetUI) new TextAreaUI());
        children.add((WidgetModel) area);
        return area;
    }

    private static <T extends WidgetParams> T geometry(T params, int x, int y, int w, int h) {
        params.x = x;
        params.y = y;
        params.width = w;
        params.height = h;
        params.visible = true;
        params.enabled = true;
        params.availableInVariant = true;
        params.layoutable = false;
        return params;
    }

    private static Color[] colors(Color normal, Color active) {
        return new Color[] { normal, active, active, normal, normal, active };
    }

    private static Color color(int r, int g, int b) {
        return new Color(new Color4b(r, g, b));
    }
}






