package dvr;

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
    private static final String FONT = "VWTextCarUI-Regular.ttf";
    private static final String FONT_BOLD = "VWTextCarUI-Bold.ttf";
    private static final String FONT_HEAD = "VWHeadCarUI-Regular.ttf";
    private static final ScheduledExecutorService TIMER = Executors.newScheduledThreadPool(1, r -> {
        Thread t = new Thread(r, "DvrPanelTimer");
        t.setDaemon(true);
        return t;
    });
    private static final ExecutorService NET = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "DvrPanelNet");
        t.setDaemon(true);
        return t;
    });

    // 日间 / 夜间两套配色（默认夜间，对齐车机主界面；主题强调色始终跟随氛围灯）
    private boolean day;
    private Color bg() { return day ? color(244, 245, 247) : color(0, 0, 0); }
    private Color card() { return day ? color(255, 255, 255) : color(26, 26, 26); }
    private Color tile() { return day ? color(232, 234, 238) : color(40, 40, 40); }
    private Color tileHi() { return day ? color(214, 218, 224) : color(54, 54, 56); }
    private Color divider() { return day ? color(224, 227, 232) : color(42, 42, 44); }
    private Color screenBg() { return day ? color(214, 218, 224) : color(10, 11, 13); }
    private Color overlayBg() { return day ? color(255, 255, 255) : color(26, 26, 26); }
    private Color fg() { return day ? color(24, 26, 30) : color(245, 245, 247); }
    private Color muted() { return day ? color(94, 100, 108) : color(176, 176, 181); }
    private Color muted2() { return day ? color(128, 134, 144) : color(126, 126, 131); }
    private Color red() { return color(224, 60, 49); }
    private Color green() { return day ? color(42, 160, 96) : color(88, 210, 124); }
    private Color track() { return day ? color(210, 214, 220) : color(52, 52, 55); }

    private static final int FALLBACK_ACCENT = 0xFCBC00;
    private int accentRgb = FALLBACK_ACCENT;
    private SkinInformationReceiver themeReceiver;

    private Color accent() { return color((accentRgb >> 16) & 255, (accentRgb >> 8) & 255, accentRgb & 255); }
    private Color accentFg() {
        double lum = 0.299 * ((accentRgb >> 16) & 255) + 0.587 * ((accentRgb >> 8) & 255) + 0.114 * (accentRgb & 255);
        return lum > 150 ? color(16, 16, 16) : color(250, 250, 250);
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
    private boolean attached;
    private TextArea recTimeLabel;

    // 状态
    private int tab = 0;              // 0 实时画面 1 我的文件 2 设置
    private int category = 0;         // 0 普通录像 1 紧急录像 2 照片
    private int page = 0;
    private boolean selecting;
    private final Set<String> selected = new HashSet<>();
    private boolean connected;
    private boolean connecting;
    private int recSeconds;
    private int recGen;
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
    private int playGen;
    private int photoGen;
    private TextArea playClockLabel;
    private TextArea playLoadingLabel;
    private String overlayChoiceKey;
    private boolean overlayConnect;
    private String connError = "";
    private int connGen;
    private String deviceModel = dvr.defaultModel();
    private String deviceVersion = "";
    private long sdCapacityKb;
    private long sdSpareKb;
    private String[] normalFiles = new String[0];
    private String[] eventFiles = new String[0];
    private String[] photoFiles = new String[0];
    private final Map<String, String> fileIdx = new HashMap<String, String>();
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
    private final Object liveLock = new Object();
    private long liveFrameSeq;
    private long livePaintSeq;
    private byte[] livePaintBuf;
    private byte[] livePaintSpare;
    private long liveLastPostNs;
    private final AtomicBoolean liveUiPosted = new AtomicBoolean(false);
    private final List<WidgetModel> liveOverlayLabels = new ArrayList<>();
    private String actionMsg = "";
    private int actionGen;
    private int livePaints;
    private long liveLastPaintLog;
    private static final AtomicLong LIVE_IMAGE_ID = new AtomicLong(31_000_000L);

    // 演示数据
    private static final String[] NORMAL = {
        "20261217153012.MP4", "20261217152512.MP4", "20261217152012.MP4", "20261217151512.MP4",
        "20261217151012.MP4", "20261217150512.MP4", "20261217150012.MP4", "20261217145512.MP4",
        "20261217145012.MP4", "20261217144512.MP4", "20261217144012.MP4", "20261217143512.MP4",
        "20261216183010.MP4", "20261216182510.MP4", "20261216182010.MP4", "20261216181510.MP4"
    };
    private static final String[] EVENT = {
        "20261217141233.MP4", "20261217133002.MP4", "20261217110245.MP4",
        "20261216194530.MP4", "20261216181211.MP4", "20261216090244.MP4"
    };
    private static final String[] PHOTO = {
        "20261217160122.JPG", "20261217151801.JPG", "20261217142010.JPG", "20261217135530.JPG",
        "20261217120505.JPG", "20261216175022.JPG", "20261216162041.JPG", "20261216110104.JPG"
    };

    private DvrPage(Container stage) {
        this.day = isSystemDayMode();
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
        TIMER.scheduleWithFixedDelay(() -> {
            try {
                if (!attached) return;
                // 页面被新版 agent 热更新摘掉后，旧页面的定时器自行关闭退出
                if (!isAttached()) { try { close(); } catch (Throwable ignored) {} return; }
                if (refreshAccent()) DvrAgent.later(this::rebuild);
            } catch (Throwable ignored) {}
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
            if (roundCache != null) roundCache.clear();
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
                if (roundCache == null) roundCache = new RoundRectCache();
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

    private boolean yielded;

    void setYielded(boolean hide) {
        if (!attached || yielded == hide) return;
        yielded = hide;
        try {
            view.set_visible(!hide);
            if (dockHome != null) dockHome.set_visible(!hide);
            if (!hide) ensureOnTop();
            view.invalidate();
            view.repaint();
            host.repaint();
            DvrAgent.log("DVR_YIELD hide=" + hide);
        } catch (Throwable error) {
            DvrAgent.log("DVR_YIELD_ERR " + error);
        }
    }

    void close() {
        if (!attached) return;
        attached = false;
        boolean hadLink = connected || connecting;
        connGen++;
        connected = false;
        connecting = false;
        stopPlayback();
        stopLiveStream();
        if (hadLink) NET.execute(() -> dvr.wifiDisconnect());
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
        s = Math.max(s, 0.55f);
        v = Math.max(v, 0.86f);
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
            buildHeader();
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
        view.setChildren(arr);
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

    private void buildHeader() {
        label("Title", "行车记录仪", 44, 16, 300, 50, 38, fg(), 0, 1, FONT_HEAD);

        // 页签在标题与右侧按钮之间居中排列
        int closeW = 104, closeX = W - 44 - closeW;
        addRR(closeX, 28, closeW, 48, 24, card());
        addClickable("Close", "退出", closeX, 28, closeW, 48, 24, fg(), 1, this::close);

        int tabH = 50, tabGap = 10, tabY = 28;
        int[] widths = {156, 156, 124};
        String[] names = {"实时画面", "我的文件", "设置"};
        int total = widths[0] + widths[1] + widths[2] + tabGap * 2;
        int x = (344 + closeX - total) / 2;
        for (int i = 0; i < 3; i++) {
            final int idx = i;
            drawTabPill("Tab" + i, names[i], x, tabY, widths[i], tabH, tab == i, () -> {
                if (tab == idx) return;
                tab = idx;
                selecting = false;
                overlayChoiceKey = null;
                if (connected) {
                    if (idx == 0) startLiveStream(); else stopLiveStream();
                }
                rebuild();
            });
            x += widths[i] + tabGap;
        }
    }

    private void drawTabPill(String id, String caption, int x, int y, int w, int h, boolean sel, Runnable action) {
        addRR(x, y, w, h, h / 2, sel ? accent() : card());
        addClickable(id, caption, x, y, w, h, 24, sel ? accentFg() : muted(), 1, action, sel ? FONT_BOLD : FONT);
    }

    private void buildFooter() {
        if (actionMsg.isEmpty()) return;
        // 实时预览页：提示浮在视频画面底部居中，不再占用底部一行
        if (tab == 0 && !liveFullscreen && playerIndex < 0 && !overlayConnect && overlayChoiceKey == null) {
            int x0 = 44, y0 = 112, x1 = W - 44, y1 = H - 24;
            int bw = x1 - x0;
            int vx = x0 + 300 + 18, vw = bw - 300 - 18, vh = y1 - y0;
            int pw = Math.min(vw - 48, 680);
            int px = vx + (vw - pw) / 2, py = y0 + vh - 84;
            addRR(px, py, pw, 42, 21, overlayBg());
            label("Foot", actionMsg, px + 20, py + 4, pw - 40, 34, 20, color(245, 245, 247), 1);
            return;
        }
        int x0 = 44, x1 = W - 44;
        int fy = H - 58;
        addRR(x0, fy, x1 - x0, 36, 18, card());
        label("Foot", actionMsg, x0 + 20, fy + 2, x1 - x0 - 40, 32, 19, fg(), 0);
    }

    // 实时画面全屏预览：视频铺满整页，只保留左上角状态和右上角退出按钮
    private void buildLiveFullscreen() {
        addRR(0, 0, W, H, 0, screenBg());
        addVideoLayer(0, 0, W, H, true);
        addShapeLayer(shapes.size());
        if (connected) {
            addRR(28, 26, 218, 46, 23, overlayBg());
            addCircle(54, 49, 6, red());
            String rec = String.format("REC  %02d:%02d", recSeconds / 60, recSeconds % 60);
            recTimeLabel = label("RecTime", rec, 70, 26, 168, 46, 22, fg(), 0);
        }
        if (!liveFrameShown) {
            liveOverlayLabels.add((WidgetModel) label("LiveTitle", "记录仪已连接", 0, H / 2 - 54, W, 50, 38, fg(), 1, 1, FONT_BOLD));
            liveOverlayLabels.add((WidgetModel) label("LiveHint", "正在启动实时画面…", 0, H / 2 + 4, W, 34, 22, muted(), 1));
        }
        int fsW = 176, fsH = 50, fsX = W - 36 - fsW, fsY = 28;
        addRR(fsX, fsY, fsW, fsH, fsH / 2, accent());
        addClickable("LiveFullscreenExit", "退出全屏", fsX, fsY, fsW, fsH, 24, accentFg(), 1, () -> {
            liveFullscreen = false;
            rebuild();
        }, FONT_BOLD);
    }

    // ---------- 实时画面 ----------
    private void buildLive() {
        int x0 = 44, y0 = 112, x1 = W - 44, y1 = H - 24;
        int bw = x1 - x0;
        // 左侧栏：顶部大号连接/断开按钮，下面三块小卡片（存储卡 / 拍照 / 紧急录像）
        int sideW = 300, sideGap = 18;
        int areaBottom = y1;
        int sx = x0;
        int vx = x0 + sideW + sideGap, vy = y0, vw = bw - sideW - sideGap, vh = areaBottom - y0;
        addRR(vx, vy, vw, vh, 28, screenBg());
        addVideoLayer(vx, vy, vw, vh);
        addShapeLayer(shapes.size()); // 视频之上的状态胶囊/按钮底色，避免被实时画面盖住

        // 左上角状态胶囊
        if (connected) {
            addRR(vx + 24, vy + 22, 218, 46, 23, overlayBg());
            addCircle(vx + 50, vy + 45, 6, red());
            String rec = String.format("REC  %02d:%02d", recSeconds / 60, recSeconds % 60);
            recTimeLabel = label("RecTime", rec, vx + 66, vy + 22, 168, 46, 22, fg(), 0);
        } else if (connecting) {
            addRR(vx + 24, vy + 22, 218, 46, 23, overlayBg());
            addCircle(vx + 50, vy + 45, 6, accent());
            label("ConnState", "正在连接…", vx + 66, vy + 22, 168, 46, 22, fg(), 0);
        } else {
            addRR(vx + 24, vy + 22, 198, 46, 23, overlayBg());
            addCircle(vx + 50, vy + 45, 6, muted2());
            label("ConnState", "未连接", vx + 66, vy + 22, 146, 46, 22, muted(), 0);
        }

        // 右上角主操作：连接/断开已放到右侧栏顶部，这里只保留全屏
        int actH = 52;
        int actY = vy + 20;
        if (connected) {
            int fsW = 112;
            int fsX = vx + vw - 24 - fsW;
            addRR(fsX, actY, fsW, actH, actH / 2, accent());
            addClickable("LiveFullscreen", "全屏", fsX, actY, fsW, actH, 23, accentFg(), 1, () -> {
                liveFullscreen = true;
                rebuild();
            }, FONT_BOLD);
        }

        // 中央提示
        int cy = vy + vh / 2;
        if (connected) {
            if (!liveFrameShown) {
                liveOverlayLabels.add((WidgetModel) label("LiveTitle", "记录仪已连接", vx, cy - 54, vw, 50, 38, fg(), 1, 1, FONT_BOLD));
                liveOverlayLabels.add((WidgetModel) label("LiveHint", "正在启动实时画面…", vx, cy + 4, vw, 34, 22, muted(), 1));
            }
            label("LiveDevice", "当前记录仪型号：" + deviceModel,
                    vx, vy + vh - 42, vw - 24, 28, 18, muted2(), 2);
        } else if (connecting) {
            label("Connecting", "正在连接记录仪…", vx, cy - 54, vw, 50, 34, fg(), 1, 1, FONT_BOLD);
            label("ConnSub", "正在连接热点 " + ssidText(), vx, cy + 2, vw, 34, 23, muted(), 1);
            label("ConnTip", "请稍候，约 5–15 秒", vx, cy + 42, vw, 30, 19, muted2(), 1);
        } else {
            label("Disconnected", "记录仪未连接", vx, cy - 54, vw, 50, 34, fg(), 1, 1, FONT_BOLD);
            label("ConnSub", "点击右上角“连接记录仪”开始连接", vx, cy + 2, vw, 34, 23, muted(), 1);
            label("ConnTip", connError.isEmpty() ? "仅手动确认后连接，不会自动切换网络" : connError,
                    vx, cy + 42, vw, 30, 19, connError.isEmpty() ? muted2() : red(), 1);
        }

        // 左侧栏内容：大号连接/断开按钮 + 三块较小的卡片
        int sideH = areaBottom - y0;
        int tileGap = 12;
        int btnH = 128, tileH = 124;
        int colTop = y0 + Math.max(0, (sideH - (btnH + tileH * 3 + tileGap * 3)) / 2);
        int colBottom = colTop + btnH + tileH * 3 + tileGap * 3;
        if (connected) {
            addRR(sx, colTop, sideW, btnH, 28, tile());
            addClickable("StopPrev", "断开记录仪", sx, colTop, sideW, btnH, 26, fg(), 1, this::stopPreview, FONT_BOLD);
        } else if (connecting) {
            addRR(sx, colTop, sideW, btnH, 28, card());
            addClickable("StopPrev", "取消连接", sx, colTop, sideW, btnH, 26, fg(), 1, this::stopPreview, FONT_BOLD);
        } else {
            addRR(sx, colTop, sideW, btnH, 28, accent());
            addClickable("Connect", "连接记录仪", sx, colTop, sideW, btnH, 26, accentFg(), 1, this::startConnect, FONT_BOLD);
        }

        int ty1 = colTop + btnH + tileGap;
        int ty2 = ty1 + tileH + tileGap;
        int ty3 = ty2 + tileH + tileGap;
        addRR(sx, ty1, sideW, tileH, 22, card());
        label("StoreHead", "存储卡", sx + 20, ty1 + 10, 140, 24, 17, muted2(), 0);
        boolean hasStore = connected && sdCapacityKb > 0;
        label("StoreVal", hasStore ? storageSummary() : "— —", sx + 20, ty1 + 36, sideW - 40, 32, 22,
                hasStore ? fg() : muted2(), 0, 1, FONT_BOLD);
        addCircle(sx + 24, ty1 + tileH - 26, 4, hasStore ? green() : muted2());
        label("StoreOk", hasStore ? "正常" : (connected ? "未检测到存储卡" : "未连接"), sx + 36, ty1 + tileH - 40, 200, 24, 16,
                hasStore ? muted() : muted2(), 0);

        boolean act = connected;
        addRR(sx, ty2, sideW, tileH, 22, act ? tile() : card());
        addClickable("Snap", "", sx, ty2, sideW, tileH, 20, fg(), 1, this::snap);
        label("SnapT", "拍照", sx + 20, ty2 + 16, sideW - 40, 34, 26, act ? fg() : muted2(), 0, 1, FONT_BOLD);
        label("SnapS", "保存当前预览截图", sx + 20, ty2 + 58, sideW - 40, 22, 16, act ? muted() : muted2(), 0);

        addRR(sx, ty3, sideW, tileH, 22, act ? red() : card());
        addClickable("Sos", "", sx, ty3, sideW, tileH, 20, fg(), 1, this::emergency);
        label("SosT", "紧急录像", sx + 20, ty3 + 16, sideW - 40, 34, 26, act ? color(255, 246, 244) : muted2(), 0, 1, FONT_BOLD);
        label("SosS", "碰撞触发 · 灵敏度设置", sx + 20, ty3 + 58, sideW - 40, 22, 16, act ? color(255, 224, 220) : muted2(), 0);
    }

    private String ssidText() {
        return dvr.ssidText();
    }

    private String storageSummary() {
        long used = Math.max(0L, sdCapacityKb - sdSpareKb);
        return String.format(Locale.US, "%.1f / %.1f GB", used / 1048576.0, sdCapacityKb / 1048576.0);
    }

    private void startConnect() {
        if (connecting || connected) return;
        overlayConnect = true;
        connError = "";
        rebuild();
    }

    private void confirmConnect() {
        overlayConnect = false;
        if (connecting || connected) return;
        connecting = true;
        connError = "";
        final int gen = ++connGen;
        rebuild();
        NET.execute(() -> {
            String wifi = dvr.wifiConnect();
            DvrAgent.log("DVR_WIFI_RESULT " + wifi);
            DvrAdapter.Info info = null;
            DvrAdapter.Lists lists = null;
            DvrAdapter.SettingsSchema loadedSettings = null;
            if (wifi.startsWith("CONNECTED")) {
                for (int attempt = 0; attempt < 3 && info == null; attempt++) {
                    try {
                        if (attempt > 0) Thread.sleep(800);
                        info = dvr.fetchInfo();
                    } catch (Throwable error) {
                        DvrAgent.log("DVR_INFO_ERR attempt=" + attempt + " " + error);
                    }
                }
                if (info != null) {
                    try {
                        lists = dvr.fetchLists();
                    } catch (Throwable error) {
                        DvrAgent.log("DVR_LIST_ERR " + error);
                        lists = new DvrAdapter.Lists();
                    }
                    try {
                        loadedSettings = dvr.fetchSettings();
                    } catch (Throwable error) {
                        DvrAgent.log("DVR_SETTINGS_ERR " + error);
                    }
                }
            }
            final DvrAdapter.Info fInfo = info;
            final DvrAdapter.Lists fLists = lists;
            final DvrAdapter.SettingsSchema fSettings = loadedSettings;
            final String wifiResult = wifi;
            DvrAgent.later(() -> {
                if (gen != connGen || !connecting) {
                    NET.execute(() -> dvr.wifiDisconnect());
                    return;
                }
                connecting = false;
                if (fInfo == null) {
                    connected = false;
                    NET.execute(() -> dvr.wifiDisconnect());
                    connError = wifiResult.startsWith("FAILED")
                            ? "连接记录仪热点失败，请确认记录仪已通电"
                            : "已连上热点，但读取记录仪接口失败";
                    DvrAgent.log("DVR_CONNECT_FAIL wifi=" + wifiResult);
                    rebuild();
                    return;
                }
                connected = true;
                connError = "";
                deviceModel = fInfo.model;
                deviceVersion = fInfo.version;
                sdCapacityKb = fInfo.capacityKb;
                sdSpareKb = fInfo.spareKb;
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
                category = 0;
                page = 0;
                selected.clear();
                recSeconds = 0;
                liveFrame = null;
                liveFrameShown = false;
                actionMsg = "";
                rebuild();
                startLiveStream();
                DvrAgent.log("DVR_CONNECTED model=" + deviceModel + " ver=" + deviceVersion
                        + " normal=" + (normalFiles == null ? 0 : normalFiles.length)
                        + " event=" + (eventFiles == null ? 0 : eventFiles.length)
                        + " photo=" + (photoFiles == null ? 0 : photoFiles.length));
                tickRec(++recGen);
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

    private void stopPreview() {
        liveFullscreen = false;
        boolean hadLink = connected || connecting;
        connGen++;
        connecting = false;
        connected = false;
        overlayConnect = false;
        connError = "";
        recGen++;
        actionMsg = "";
        liveFrame = null;
        liveFrameShown = false;
        stopLiveStream();
        if (hadLink) NET.execute(() -> dvr.wifiDisconnect());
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
            livePaintSpare = null;
        }
        liveLastPostNs = 0L;
        liveOverlayLabels.clear();
        livePaints = 0;
        boolean ok = liveStream.start((frame, w, h) -> {
            synchronized (liveLock) {
                liveFrame = frame;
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

    private void stopLiveStream() {
        liveUiPosted.set(false);
        if (liveStream != null) liveStream.stop();
        if (connected) NET.execute(() -> dvr.setAppLive(false));
    }

    private void onLiveFrame() {
        try {
            if (!attached || !connected || tab != 0) return;
            if (!liveFrameShown) {
                liveFrameShown = true;
                for (WidgetModel m : liveOverlayLabels) {
                    try { m.set_visible(false); } catch (Throwable ignored) {}
                }
                DvrAgent.log("LIVE_FIRST_FRAME w=" + liveFrameW + " h=" + liveFrameH);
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

    private void snap() {
        if (!connected) return;
        DvrAgent.log("DVR_SNAP_DEVICE_REQUEST");
        flashAction("正在让记录仪拍照并保存到存储卡…");
        rebuild();
        NET.execute(() -> {
            String msg;
            DvrAdapter.Lists refreshed = null;
            try {
                boolean ok = dvr.snapshot();
                if (ok) {
                    try { refreshed = dvr.fetchLists(); } catch (Throwable error) { DvrAgent.log("DVR_SNAP_REFRESH_ERR " + error); }
                    msg = "已保存到记录仪存储卡";
                } else {
                    msg = "拍照失败：记录仪未返回成功";
                }
            } catch (Throwable error) {
                DvrAgent.log("DVR_SNAP_ERR " + error);
                msg = "拍照失败：" + error.getMessage();
            }
            final String out = msg;
            final DvrAdapter.Lists listsOut = refreshed;
            DvrAgent.later(() -> {
                if (!attached || !connected) return;
                if (listsOut != null) {
                    normalFiles = listsOut.normal;
                    eventFiles = listsOut.event;
                    photoFiles = listsOut.photo;
                    fileIdx.clear();
                    fileIdx.putAll(listsOut.idxByName);
                }
                flashAction(out);
                rebuild();
            });
        });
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
        return category == 0 ? normalFiles : category == 1 ? eventFiles : photoFiles;
    }

    private int perPage() { return 8; }

    private void buildFiles() {
        int x0 = 44, x1 = W - 44, bw = x1 - x0;
        // 第一行：分类 + 选择 / 排序
        String[] names = {"普通录像", "紧急录像", "照片"};
        int catW = 142, catGap = 10;
        for (int i = 0; i < 3; i++) {
            final int idx = i;
            int cx = x0 + i * (catW + catGap);
            drawTabPill("Cat" + i, names[i], cx, 112, catW, 48, i == category, () -> {
                category = idx;
                page = 0;
                selected.clear();
                rebuild();
            });
        }
        int selW = 122, sortW = 134;
        int sortX = x1 - selW - 10 - sortW;
        int selX = x1 - selW;
        addRR(sortX, 112, sortW, 48, 24, card());
        addClickable("Sort", "最新 ↓", sortX, 112, sortW, 48, 23, muted(), 1, () -> {});
        addRR(selX, 112, selW, 48, 24, selecting ? accent() : card());
        addClickable("SelectMode", selecting ? "完成" : "选择", selX, 112, selW, 48, 23,
                selecting ? accentFg() : fg(), 1, () -> {
                    selecting = !selecting;
                    if (!selecting) selected.clear();
                    rebuild();
                });

        // 第二行：选择模式操作 / 翻页
        int y2 = 172, h2 = 42;
        String[] list = currentList();
        int pages = Math.max(1, (list.length + perPage() - 1) / perPage());
        int nextW = 104;
        int nextX = x1 - nextW;
        int prevX = nextX - 94 - 104;
        addRR(prevX, y2, 104, h2, 21, page > 0 ? card() : tile());
        addClickable("Prev", "上一页", prevX, y2, 104, h2, 21, page > 0 ? fg() : muted2(), 1, () -> {
            if (page > 0) { page--; selected.clear(); rebuild(); }
        });
        label("PageLabel", (page + 1) + " / " + pages, prevX + 104, y2, 94, h2, 21, muted(), 1);
        addRR(nextX, y2, nextW, h2, 21, page < pages - 1 ? card() : tile());
        addClickable("Next", "下一页", nextX, y2, nextW, h2, 21, page < pages - 1 ? fg() : muted2(), 1, () -> {
            if (page < pages - 1) { page++; selected.clear(); rebuild(); }
        });

        int start = page * perPage();
        final int base = start;
        int end = Math.min(list.length, start + perPage());
        int count = Math.max(0, end - start);
        if (selecting) {
            boolean allSel = count > 0 && selected.size() >= count;
            addRR(x0, y2, 100, h2, 21, card());
            addClickable("SelAll", allSel ? "取消" : "全选", x0, y2, 100, h2, 21, fg(), 1, () -> {
                if (count > 0 && selected.size() >= count) selected.clear();
                else for (int i = start; i < end; i++) selected.add(list[i]);
                rebuild();
            });
            label("SelCount", "已选 " + selected.size() + " / " + count, x0 + 116, y2, 180, h2, 21, muted(), 0);
            addRR(x0 + 290, y2, 126, h2, 21, red());
            addClickable("DelSel", "删除所选", x0 + 290, y2, 126, h2, 21, color(255, 255, 255), 1, () -> {
                if (!connected || selected.isEmpty()) return;
                final Set<String> targets = new HashSet<>(selected);
                flashAction("正在删除 " + targets.size() + " 个文件…");
                rebuild();
                NET.execute(() -> {
                    final Set<String> done = new HashSet<String>();
                    String err = "";
                    for (String n : targets) {
                        try {
                            if (dvr.deleteEvent(fileIdx.get(n), n)) done.add(n);
                            else err = "记录仪拒绝删除";
                        } catch (Throwable e) {
                            err = e.getMessage() == null ? e.toString() : e.getMessage();
                        }
                    }
                    final String errOut = err;
                    DvrAgent.later(() -> {
                        if (done.size() > 0) {
                            normalFiles = removeNames(normalFiles, done);
                            eventFiles = removeNames(eventFiles, done);
                            photoFiles = removeNames(photoFiles, done);
                            selected.removeAll(done);
                            if (selected.isEmpty()) selecting = false;
                        }
                        flashAction(done.isEmpty()
                                ? ("删除失败：" + errOut)
                                : ("已删除 " + done.size() + " 个文件" + (done.size() < targets.size() ? "，部分失败：" + errOut : "")));
                        rebuild();
                    });
                });
            });
        } else {
            label("CountLabel", "共 " + list.length + " 个文件", x0, y2, 220, h2, 21, muted2(), 0);
        }

        int listTop = 230;
        int cols = 4, rows = 2, gap = 14;
        int cardW = (bw - gap * (cols - 1)) / cols;
        int cardH = (H - 24 - listTop - gap) / rows;
        for (int i = 0; i < count; i++) {
            String name = list[start + i];
            int c = i % cols, r = i / cols;
            int x = x0 + c * (cardW + gap);
            int y = listTop + r * (cardH + gap);
            boolean sel = selected.contains(name);
            final String fname = name;
            final int cardIndex = i;
            addRR(x, y, cardW, cardH, 24, sel ? accent() : (i % 2 == 0 ? card() : tile()));
            String up = name.toUpperCase(Locale.US);
            String tag = up.endsWith(".JPG") ? "照片" : (category == 1 ? "紧急录像" : "▶ 录像");
            label("CardTag" + i, tag, x + 18, y + 16, cardW - 120, 28, 19, sel ? accentFg() : muted2(), 0);
            label("CardTime" + i, prettyTime(name), x + 18, y + cardH - 68, cardW - 36, 36, 26, sel ? accentFg() : fg(), 0, 1, FONT_BOLD);
            String detail = up.endsWith(".JPG") ? "记录仪照片"
                    : (resolution + " · " + durationLabel(guessDuration(name)));
            label("CardSub" + i, detail, x + 18, y + cardH - 32, cardW - 36, 22, 17, sel ? accentFg() : muted2(), 0);
            if (sel) label("CardChk" + i, "✓ 已选", x + cardW - 104, y + 16, 86, 28, 19, accentFg(), 2);
            addClickable("Card" + i, "", x, y, cardW, cardH, 16, fg(), 1, () -> {
                if (selecting) {
                    if (selected.contains(fname)) selected.remove(fname); else selected.add(fname);
                    rebuild();
                } else {
                    openPlayer(base + cardIndex);
                }
            });
        }
        if (count == 0) {
            label("Empty", connected ? "暂无文件" : "未连接记录仪", x0, listTop + 60, bw, 46, 30, muted(), 1);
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
                    if (gen != photoGen || playerIndex < 0) return;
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
                    if (gen != photoGen || playerIndex < 0) return;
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
        try {
            if (!attached || playerIndex < 0 || gen != playGen || playerIsPhoto) return;
            byte[] frame;
            int fw, fh;
            synchronized (playFrameLock) {
                playFramePostQueued = false;
                if (!playFramePending) return;
                frame = playPendingFrame;
                fw = playPendingW;
                fh = playPendingH;
                playPendingFrame = null;
                playFramePending = false;
            }
            playFrame = frame;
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
        int x0 = 44, x1 = W - 44;

        // 默认窗口播放；点右上角“全屏”后利用左侧主栏外的整块区域，控件叠在视频上。
        int vx, vy, vw, vh;
        if (playFullscreen) {
            vx = 0; vy = 0; vw = W; vh = H;
            addRR(vx, vy, vw, vh, 0, screenBg());
        } else {
            vx = x0; vy = 94; vw = x1 - x0; vh = H - 94 - 184;
            addRR(vx, vy, vw, vh, 28, screenBg());
        }
        addMediaLayer(vx, vy, vw, vh, playFullscreen);
        addShapeLayer(shapes.size()); // 视频之上再铺一层按钮/胶囊底色，避免全屏时被视频盖住
        int cx = vx + vw / 2, cy = vy + vh / 2;

        addRR(x0, 24, 126, 48, 24, card());
        addClickable("BackHit", "← 返回", x0, 24, 126, 48, 23, fg(), 1, () -> {
            stopPlayback();
            playerIndex = -1;
            rebuild();
        });
        label("FileName", name, x0 + 146, 24, 760, 48, 28, fg(), 0, 1, FONT_BOLD);
        String ts = timestamp14(name);
        String date = ts.length() >= 8 ? ts.substring(0, 8).replaceFirst("(\\d{4})(\\d{2})(\\d{2})", "$1-$2-$3") : "";
        label("FileDate", date, x1 - 260, 24, 260, 48, 22, muted2(), 2);
        // 全屏按钮放在播放画面右上角，位置和实时画面预览一致；全屏时自然位于整屏右上角
        int fsW = 140, fsH = 48;
        int fsX = vx + vw - 24 - fsW, fsY = vy + 20;
        addRR(fsX, fsY, fsW, fsH, 24, accent());
        addClickable("Fullscreen", playFullscreen ? "退出全屏" : "全屏", fsX, fsY, fsW, fsH, 24, accentFg(), 1, () -> {
            playFullscreen = !playFullscreen;
            rebuild();
        }, FONT_BOLD);

        if (playerIsPhoto) {
            if (photoLoading) label("PhotoHint", "正在读取照片…", vx, cy - 20, vw, 44, 26, muted(), 1);
            else if (!playError.isEmpty()) label("PhotoHint", playError, vx, cy - 20, vw, 44, 26, color(255, 120, 110), 1);
        } else {
            if (!playError.isEmpty()) {
                label("PlayHint", playError, vx, cy - 20, vw, 44, 26, color(255, 120, 110), 1);
            } else if (!playing) {
                label("PlayIcon", playEnded ? "↻" : "▶", cx - 42, cy - 64, 84, 84, 34, fg(), 1);
                String hint = playEnded ? "播放完成 · 点此重播" : "已暂停 · 点此继续";
                label("PlayHint", hint, vx, cy + 50, vw, 34, 24, muted(), 1);
                addClickable("PlayCenter", "", cx - 70, cy - 82, 140, 140, 20, fg(), 1, this::togglePlay);
            } else if (playFrame == null) {
                playLoadingLabel = label("PlayHint", "正在加载录像…", vx, cy - 20, vw, 44, 26, muted(), 1);
            }

            int px = x0 + 40, pw = vw - 80, py = H - 118;
            addProgressLayer(px, py, pw, 8);
            int shownSec = Math.min(playTotalSec, playFrames / dvr.fileFps());
            lastClockText = fmtClock(shownSec) + " / " + fmtClock(playTotalSec);
            playClockLabel = label("Clock", lastClockText, px, py + 18, 360, 32, 22, muted(), 0);
        }

        int by = H - 86, bh = 52;
        int mid = W / 2;
        addRR(mid - 266, by, 136, bh, 26, card());
        addClickable("PrevClip", playerIsPhoto ? "上一张" : "上一段", mid - 266, by, 136, bh, 23, fg(), 1, () -> openPlayer(idx - 1));
        if (playerIsPhoto) {
            addRR(mid - 74, by, 148, bh, 26, accent());
            addClickable("ReloadPhoto", "刷新", mid - 74, by, 148, bh, 24, accentFg(), 1, () -> {
                if (playerIndex < 0) return;
                String[] l = currentList();
                if (playerIndex < l.length && isPhotoName(l[playerIndex])) {
                    stopPlayback();
                    playerIsPhoto = true;
                    photoLoading = true;
                    rebuild();
                    startPhotoLoad(l[playerIndex]);
                }
            }, FONT_BOLD);
        } else {
            String playLabel = playEnded ? "重播" : (playing ? "暂停" : "播放");
            addRR(mid - 74, by, 148, bh, 26, accent());
            addClickable("Play", playLabel, mid - 74, by, 148, bh, 24, accentFg(), 1, this::togglePlay, FONT_BOLD);
        }
        addRR(mid + 130, by, 136, bh, 26, card());
        addClickable("NextClip", playerIsPhoto ? "下一张" : "下一段", mid + 130, by, 136, bh, 23, fg(), 1, () -> openPlayer(idx + 1));
    }

    // ---------- 设置 ----------
private void buildSettings() {
        int x0 = 44, x1 = W - 44, bw = x1 - x0;
        int y0 = 112, y1 = H - 24;
        int infoH = 116, gap = 18;
        int infoY = y1 - infoH;
        int cardH = infoY - gap - y0;
        int cardW = (bw - gap) / 2;
        int rx = x0 + cardW + gap;

        addRR(x0, y0, cardW, cardH, 28, card());
        addRR(rx, y0, cardW, cardH, 28, card());
        label("SetLeftHead", "录像设置", x0 + 30, y0 + 18, cardW - 60, 30, 20, muted2(), 0);
        label("SetRightHead", "辅助设置", rx + 30, y0 + 18, cardW - 60, 30, 20, muted2(), 0);
        addRR(x0 + 30, y0 + 56, cardW - 60, 2, 0, divider());
        addRR(rx + 30, y0 + 56, cardW - 60, 2, 0, divider());

        // 设置项来自适配器 schema；日间模式是 HMI 页面本地主题开关，不属于记录仪设置。
        final List<DvrAdapter.SettingItem> items = new ArrayList<DvrAdapter.SettingItem>(settings.items);
        items.add(new DvrAdapter.SettingItem("__day", "日间模式", "toggle",
                day ? "on" : "off", "页面日间/夜间主题", null));

        int leftCount = Math.min(4, (items.size() + 1) / 2);
        int rightCount = items.size() - leftCount;
        int maxRows = Math.max(1, Math.max(leftCount, rightCount + 1));
        int rowH = Math.min(86, (cardH - 58 - 8) / maxRows);

        for (int i = 0; i < leftCount; i++) {
            drawSettingRow(items.get(i), "SetL" + i, x0, y0 + 58 + i * rowH, cardW, rowH);
        }
        for (int i = 0; i < rightCount; i++) {
            drawSettingRow(items.get(leftCount + i), "SetR" + i, rx, y0 + 58 + i * rowH, cardW, rowH);
        }

        int statusY = y0 + 58 + rightCount * rowH;
        label("SetInfoL", "设备状态", rx + 30, statusY, cardW - 240, rowH, 25, fg(), 0);
        addCircle(rx + cardW - 30 - 88, statusY + rowH / 2, 5, connected ? green() : muted2());
        label("SetInfoV", connected ? "正常" : "未连接", rx + cardW - 30 - 76, statusY, 76, rowH, 23, muted(), 0);

        // 底部存储卡信息
        addRR(x0, infoY, bw, infoH, 28, card());
        label("InfoHead", "存储卡", x0 + 30, infoY + 16, 200, 26, 19, muted2(), 0);
        boolean hasStore = connected && sdCapacityKb > 0;
        label("Info1", hasStore ? "已用 " + storageSummary() : (connected ? "未检测到存储卡" : "未连接记录仪"),
                x0 + 30, infoY + 44, 620, 34, 26, hasStore ? fg() : muted2(), 0, 1, FONT_BOLD);
        label("Info3", "软件版本 0.5.8 · 记录仪固件 " + (deviceVersion.isEmpty() ? "—" : deviceVersion),
                x0 + 30, infoY + 80, 620, 24, 18, muted2(), 0);
        label("Info4", "录像分辨率 " + resolution, x0 + bw - 420, infoY + 78, 390, 26, 18, muted2(), 2);
    }

    private void drawSettingRow(final DvrAdapter.SettingItem item, String id, int cx, int ry, int cardW, int rowH) {
        if (item.isToggle()) {
            final boolean on = "on".equalsIgnoreCase(item.value);
            label(id + "L", item.label, cx + 30, ry, cardW - 170, rowH, 25, fg(), 0);
            drawToggle(cx + cardW - 30 - 76, ry + rowH / 2 - 20, on, () -> {
                if ("__day".equals(item.key)) {
                    day = !day;
                } else {
                    item.value = on ? "off" : "on";
                    final String v = item.value;
                    if (connected) NET.execute(() -> dvr.saveSetting(item.key, v));
                }
                rebuild();
            }, id + "T", cx + 30, ry, cardW - 60, rowH);
        } else if (item.isChoice()) {
            label(id + "L", item.label, cx + 30, ry, cardW - 240, rowH, 25, fg(), 0);
            drawChoice(id + "V", item.displayValue() + "  ›", cx + cardW - 30 - 190,
                    ry + rowH / 2 - 22, 190, 44, () -> {
                        overlayChoiceKey = item.key;
                        rebuild();
                    });
        }
    }

    private void drawToggle(int x, int y, boolean on, Runnable action, String id, int hx, int hy, int hw, int hh) {
        addRR(x, y, 76, 40, 20, on ? accent() : track());
        addCircle(on ? x + 56 : x + 20, y + 20, 15, on ? accentFg() : muted());
        addClickable(id, "", hx, hy, hw, hh, 20, fg(), 1, action);
    }

    private void drawChoice(String id, String caption, int x, int y, int w, int h, Runnable action) {
        addRR(x, y, w, h, h / 2, tile());
        addClickable(id, caption, x, y, w, h, 22, fg(), 1, action);
    }

    private static String cycle(String cur, String[] opts) {
        for (int i = 0; i < opts.length; i++) if (opts[i].equals(cur)) return opts[(i + 1) % opts.length];
        return opts[0];
    }

    private void buildConnectPopup() {
        int bw = 640, bh = 330;
        int bx = (W - bw) / 2, by = (H - bh) / 2;
        addRR(bx, by, bw, bh, 28, card());
        label("ConnTitle", "连接记录仪", bx + 32, by + 24, bw - 64, 42, 32, fg(), 0, 1, FONT_BOLD);
        label("ConnLine1", "将使用车机无线客户端连接记录仪热点：", bx + 32, by + 78, bw - 64, 30, 22, muted(), 0);
        label("ConnSsid", ssidText(), bx + 32, by + 112, bw - 64, 34, 26, accent(), 0, 1, FONT_BOLD);
        label("ConnLine2", "不会关闭车机热点，也不会自动切换网络。", bx + 32, by + 164, bw - 64, 28, 21, muted2(), 0);
        label("ConnLine3", "连接期间车机 2.4G 热点可能短暂波动。", bx + 32, by + 198, bw - 64, 28, 21, muted2(), 0);
        int btnY = by + bh - 68, btnW = 150, btnH = 48;
        addRR(bx + bw - 32 - btnW, btnY, btnW, btnH, 24, tile());
        addClickable("ConnCancel", "取消", bx + bw - 32 - btnW, btnY, btnW, btnH, 23, fg(), 1, () -> {
            overlayConnect = false;
            rebuild();
        });
        addRR(bx + bw - 32 - btnW * 2 - 14, btnY, btnW, btnH, 24, accent());
        addClickable("ConnOk", "连接", bx + bw - 32 - btnW * 2 - 14, btnY, btnW, btnH, 23, accentFg(), 1,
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
        int bw = 480, bh = 98 + n * 66 + 60;
        int bx = (W - bw) / 2, by = (H - bh) / 2;
        addRR(bx, by, bw, bh, 28, card());
        label("PopupTitle", item.label, bx + 30, by + 22, bw - 60, 40, 30, fg(), 0, 1, FONT_BOLD);
        label("PopupSub", item.hint.isEmpty() ? "请选择" : item.hint, bx + 30, by + 60, bw - 60, 26, 18, muted2(), 0);
        for (int i = 0; i < n; i++) {
            final DvrAdapter.Option opt = item.options.get(i);
            int oy = by + 98 + i * 66;
            boolean sel = opt.value.equals(item.value);
            addRR(bx + 30, oy, bw - 60, 54, 27, sel ? accent() : tile());
            addClickable("Opt" + i, opt.label + (sel ? "  · 当前" : ""), bx + 30, oy, bw - 60, 54, 23,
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
        final int kind; // 0 = 圆角矩形, 1 = 圆
        final int x, y, w, h, r, cr, cg, cb;
        Shape(int kind, int x, int y, int w, int h, int r, Color c) {
            this.kind = kind; this.x = x; this.y = y; this.w = w; this.h = h; this.r = r;
            this.cr = Math.max(0, Math.min(255, c.getDayColor().getRed()));
            this.cg = Math.max(0, Math.min(255, c.getDayColor().getGreen()));
            this.cb = Math.max(0, Math.min(255, c.getDayColor().getBlue()));
        }
    }

    private void addRR(int x, int y, int w, int h, int r, Color color) {
        shapes.add(new Shape(0, x, y, w, h, r, color));
    }

    private void addCircle(int cx, int cy, int radius, Color color) {
        shapes.add(new Shape(1, cx - radius, cy - radius, radius * 2, radius * 2, radius, color));
    }

    private static final class ShapeLayerUI implements WidgetUI {
        private final List<Shape> shapes;
        private final int fromIndex;
        private WidgetModel widget;
        private RectangleDrawable rect;
        private RoundRectCache roundCache;
        private DrawableManager lastManager;

        ShapeLayerUI(List<Shape> shapes) { this(shapes, 0); }
        ShapeLayerUI(List<Shape> shapes, int fromIndex) { this.shapes = shapes; this.fromIndex = Math.max(0, fromIndex); }
        public void init() {}
        public void deInit() {
            try { if (rect != null) rect.dispose(); } catch (Throwable ignored) {}
            if (roundCache != null) roundCache.clear();
            rect = null;
            roundCache = null;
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
                    Color4b col = new Color4b(s.cr, s.cg, s.cb, 255);
                    int x = ox + s.x, y = oy + s.y, sw = s.w, sh = s.h;
                    if (s.kind == 0) {
                        // 卡片/按钮用抗锯齿圆角纹理（单次 draw call），半径封顶 18px，贴近原车 HMI 的细腻小圆角
                        int rad = Math.min(s.r, 18);
                        if (rad <= 0 || sw < 4 || sh < 4) { fill(x, y, sw, sh, col); continue; }
                        if (roundCache == null) roundCache = new RoundRectCache();
                        roundCache.draw(dm, x, y, sw, sh, rad, s.cr, s.cg, s.cb);
                        continue;
                    }
                    int r = Math.min(sw, sh) / 2;
                    if (r <= 0) { fill(x, y, sw, sh, col); continue; }
                    // 圆形（开关圆钮/状态点）同样用圆角纹理，天然抗锯齿
                    if (sw < 4 || sh < 4) { fill(x, y, sw, sh, col); continue; }
                    if (roundCache == null) roundCache = new RoundRectCache();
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
                    // 双缓冲轮换：上一帧交给 HMI/GPU 的字节数组不再被下一帧立刻覆盖
                    byte[] dst;
                    if (livePaintSpare != null && livePaintSpare.length == need) {
                        dst = livePaintSpare;
                        livePaintSpare = livePaintBuf;
                    } else {
                        dst = new byte[need];
                        livePaintSpare = livePaintBuf;
                    }
                    System.arraycopy(liveFrame, 0, dst, 0, need);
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
                        sw = Math.max(1, (int) Math.round(fh * da));
                        sx = (fw - sw) / 2;
                    } else {
                        sh = Math.max(1, (int) Math.round(fw / da));
                        sy = (fh - sh) / 2;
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
            if (roundCache != null) roundCache.clear();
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
                            sy = (fh - sh) / 2;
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
                    if (roundCache == null) roundCache = new RoundRectCache();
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
            if (roundCache != null) roundCache.clear();
            roundCache = null;
        }
        public WidgetModel getWidget() { return widget; }
        public void setWidget(WidgetModel widget) { this.widget = widget; }

        public void paint(Graphics3D g3d, de.vw.mib.widgets.models.ViewModel viewModel, WidgetModel wm,
                          Rectangle clip, Rectangle bounds, boolean enabled, float alpha, int mode) {
            try {
                try { g3d.setBlendingEnabled(true); } catch (Throwable ignored) {}
                if (roundCache == null) roundCache = new RoundRectCache();
                DrawableManager dm = g3d.getDrawableManager();
                int tr = day ? 210 : 52, tg = day ? 214 : 52, tb = day ? 220 : 55;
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
        area.setUI((WidgetUI) new ShapeLayerUI(shapes, fromIndex));
        children.add((WidgetModel) area);
    }

    // ====================== 控件工厂 ======================

    private void addClickable(String id, String caption, int x, int y, int w, int h, int size, Color color, int align, Runnable action) {
        addClickable(id, caption, x, y, w, h, size, color, align, action, FONT);
    }

    private void addClickable(String id, String caption, int x, int y, int w, int h, int size, Color color, int align, Runnable action, String font) {
        ButtonParams params = geometry(new ButtonParams(), x, y, w, h);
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

