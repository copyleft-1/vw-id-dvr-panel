package dvr;

import de.vw.mib.app.framework.AppDefinition;
import de.vw.mib.asl.api.system.ASLSystemAPI;
import de.vw.mib.asl.api.system.ASLSystemFactory;
import de.vw.mib.asl.api.system.KeyAdapter;
import de.vw.mib.asl.api.system.KeyListener;
import de.vw.mib.app.framework.assembly.CioFilterData;
import de.vw.mib.cio.CioActionParameters;
import de.vw.mib.cio.CioDictionary;
import de.vw.mib.cio.CioExecutor;
import de.vw.mib.cio.CioIntent;
import de.vw.mib.cio.ContentInformationObject;
import de.vw.mib.cio.app.framework.AppFrameworkCioFactory;
import de.vw.mib.configuration.ConfigurationManager;
import de.vw.mib.desktop.ViewHandlerProvider;
import de.vw.mib.viewmanager.internal.ViewHandler;
import de.vw.mib.widgets.models.ViewModel;
import de.vw.mib.desktop.DesktopManager;
import de.vw.mib.desktop.internal.DesktopManagerImpl;
import de.vw.mib.event.dispatcher.FrameworkEventDispatcher;
import de.vw.mib.timer.Invoker;
import de.vw.mib.widgets.Container;
import de.vw.mib.widgets.View;
import de.vw.mib.widgets.models.WidgetModel;
import de.vw.mib.widgets.internal.ServiceManager;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.FutureTask;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.osgi.framework.BundleContext;
import org.osgi.framework.ServiceReference;

/** Registers a "行车记录仪" entry in the original app grid and hosts the DVR page. */
public final class DvrAgent {
    private static final String ACTION = "MenuAction";
    private static final String USAGE = "GridMenuAction";
    private static final String CIO_NAME = "DvrPanelAction";
    private static final String APP = "DvrPanel";
    private static final String TITLE = "行车记录仪";
    private static final String INTENT = APP + "Open";
    private static final AppDefinition DEFINITION = new AppDefinition.EmptyAppDefinition() {
        public String getAppName() { return APP; }
        public String getAppInstanceName() { return APP; }
    };
    private static final ScheduledExecutorService WORKERS = Executors.newScheduledThreadPool(1, r -> {
        Thread t = new Thread(r, "DvrPanel");
        t.setDaemon(true);
        return t;
    });
    private static ContentInformationObject entry;
    private static DvrPage page;
    private static KeyAdapter homeKeyListener;
    private static boolean watchdogStarted;
    private static java.util.concurrent.ScheduledFuture<?> yieldGuard;
    private static boolean yieldActive;
    private static String baseDir = "";

    /** 资源文件（图标、背景图等）的 file:// URI，资源与 dvr-agent.jar 放在同一目录。 */
    static String resourceUri(String name) {
        return Paths.get(baseDir).resolve(name).toUri().toASCIIString();
    }

    private DvrAgent() {}

    public static void agentmain(String options) {
        String[] parts = options.split("\n", -1);
        if (parts.length != 3) throw new IllegalArgumentException("Missing agent request");
        final String op = parts[0];
        final Path reply = Paths.get(parts[1]);
        final String jar = parts[2];
        WORKERS.execute(() -> {
            String result;
            try {
                result = run(op, jar);
            } catch (Throwable error) {
                Throwable cause = error.getCause() == null ? error : error.getCause();
                result = "ERROR " + cause.getClass().getSimpleName() + " " + String.valueOf(cause.getMessage()).replace('\n', ' ');
            }
            try {
                Files.write(reply.resolveSibling("reply.pending"), (result + "\n").getBytes(StandardCharsets.UTF_8));
                Files.move(reply.resolveSibling("reply.pending"), reply, java.nio.file.StandardCopyOption.ATOMIC_MOVE);
            } catch (Exception ignored) {
            }
        });
    }

    private static String run(String op, String jar) throws Exception {
        if ("ping".equals(op)) return "ATTACH_OK java=" + System.getProperty("java.version");
        FutureTask<String> task = new FutureTask<>(() -> apply(op, jar));
        ((Invoker) service(FrameworkEventDispatcher.class)).invoke(task);
        return task.get(60, TimeUnit.SECONDS);
    }

    private static String apply(String op, String jar) {
        switch (op) {
            case "install": return install(jar);
            case "reload": return reload(jar);
            case "status": return status();
            case "cleanup": return cleanup();
            case "open": openPage(); return "OPEN_OK mounted=" + (page != null && page.isMounted());
            case "scanborder": scanBorderAsync(); return "BORDER_SCAN_STARTED";
            default: throw new IllegalArgumentException("Unknown operation " + op);
        }
    }

    private static String install(String jar) {
        CioDictionary dictionary = service(CioDictionary.class);
        String filter = gridFilter();
        CioIntent[] grid = dictionary.getCioIntentsByFilter(filter);
        if (grid == null || grid.length == 0) throw new IllegalStateException("Original app grid is not ready");
        Path icon = Paths.get(jar).resolveSibling("dvr.png");
        baseDir = Paths.get(jar).toAbsolutePath().getParent().toString();
        if (!Files.isRegularFile(icon)) throw new IllegalStateException("DVR icon is missing");
        String iconUri = icon.toUri().toASCIIString();
        if (entry != null && entry.isRegistered()) return verify(filter, iconUri);
        if (entry == null && find(dictionary.getCioIntents(ACTION), INTENT) != null) throw new IllegalStateException("Intent already registered");
        if (entry == null) {
            entry = service(AppFrameworkCioFactory.class).createCio(DEFINITION)
                    .setCioName(CIO_NAME).setCioIntentName(INTENT)
                    .register(ACTION, USAGE, new CioExecutor() {
                        public boolean onCioIntentRegistration(ContentInformationObject cio) { return false; }
                        public void execute(ContentInformationObject cio, CioActionParameters parameters) {
                            log("MENU_ACTION id=" + cio.getCioIntentId());
                            openPage();
                        }
                    });
            entry.setCustomTextOfVisualization(TITLE);
            entry.setCustomDynamicImage(new org.dsi.ifc.global.ResourceLocator(iconUri));
            entry.setAvailable(true);
            entry.setVisible(true);
        }
        String result = verify(filter, iconUri);
        startHomeKeyListener();
        // 不启用 watchdog：HMI 自己切主菜单/设置向导时由 HMI 接管屏幕，避免把页面反复顶回来
        return result;
    }

    /** 雷达/泊车弹层自动让位：检测到可见的 OPS/泊车组件时隐藏 VW HUB 页面，弹层结束再恢复。 */
    private static void startYieldGuard() {
        if (yieldGuard != null) return;
        yieldGuard = WORKERS.scheduleWithFixedDelay(() -> {
            final DvrPage dvr = page;
            if (dvr == null) return;
            try {
                FutureTask<Boolean> task = new FutureTask<>(() -> {
                    boolean active = radarOverlayVisible();
                    dvr.setYielded(active);
                    return active;
                });
                ((Invoker) service(FrameworkEventDispatcher.class)).invoke(task);
                boolean active = task.get(2, TimeUnit.SECONDS);
                if (active != yieldActive) {
                    yieldActive = active;
                    log("RADAR_YIELD active=" + active);
                }
            } catch (Throwable error) {
                log("RADAR_YIELD_ERR " + error);
            }
        }, 150, 250, TimeUnit.MILLISECONDS);
    }

    private static boolean radarOverlayVisible() {
        try {
            DesktopManager desktop = service(DesktopManager.class);
            if (!(desktop instanceof DesktopManagerImpl) || ((DesktopManagerImpl) desktop).getScreen() == null)
                return false;
            Container root = (Container) ((DesktopManagerImpl) desktop).getScreen();
            java.util.ArrayList<WidgetModel> stack = new java.util.ArrayList<>();
            stack.add(root);
            int visited = 0;
            while (!stack.isEmpty() && visited < 6000) {
                WidgetModel w = stack.remove(stack.size() - 1);
                visited++;
                if (w == null || !w.is_visible()) continue;
                if (isParkingWidget(w) && w.get_width() > 0 && w.get_height() > 0) {
                    if (!yieldActive) log("RADAR_MATCH cls=" + w.getClass().getName() + " name=" + w.get_name()
                            + " " + w.get_width() + "x" + w.get_height());
                    return true;
                }
                if (w instanceof Container) {
                    WidgetModel[] children = ((Container) w).getChildren();
                    if (children != null) {
                        for (WidgetModel child : children) if (child != null) stack.add(child);
                    }
                }
            }
        } catch (Throwable ignored) {}
        return false;
    }

    private static boolean isParkingWidget(WidgetModel w) {
        try {
            String cls = w.getClass().getName();
            // OPS 才是原厂雷达/泊车距离显示组件；不要按 widget 名字模糊匹配，HMI 树里有常驻控件会误命中
            if (cls.equals("de.vw.mib.widgets.OPS")) return true;
            String simple = cls.substring(cls.lastIndexOf('.') + 1);
            if (simple.equals("OPS") || simple.startsWith("OPS$")) return true;
            return false;
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** 通知中心/控制中心抽屉是 ScreenAreaControlCenter 里的 WindowWidget；关闭时停在屏幕上方 y≈-高度，打开时滑到 y≥0。 */
    private static boolean isControlCenterWindow(WidgetModel w) {
        try {
            String cls = w.getClass().getName();
            String simple = cls.substring(cls.lastIndexOf('.') + 1);
            if (!simple.equals("WindowWidget")) return false;
            int depth = 0;
            WidgetModel p = w.getParent();
            while (p != null && depth++ < 8) {
                String name = p.get_name();
                if (name != null && (name.equals("ScreenAreaControlCenter")
                        || name.equals("SYSTEM_CONTROLCENTER_MAIN"))) return true;
                p = p.getParent();
            }
        } catch (Throwable ignored) {}
        return false;
    }

    private static boolean effectiveVisible(WidgetModel w) {
        try {
            int depth = 0;
            while (w != null && depth++ < 20) {
                if (!w.is_visible()) return false;
                w = w.getParent();
            }
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** 看门狗：HMI 自己切屏（主界面、设置向导等）后若把页面挤掉，这里把当前页面重新放回 Screen 根容器最上层。 */
    private static void startWatchdog() {
        if (watchdogStarted) return;
        watchdogStarted = true;
        WORKERS.scheduleWithFixedDelay(() -> {
            final DvrPage dvr = page;
            if (dvr == null) return;
            try {
                FutureTask<String> task = new FutureTask<>(() -> {
                    dvr.ensureOnTop();
                    return "OK";
                });
                ((Invoker) service(FrameworkEventDispatcher.class)).invoke(task);
                task.get(5, TimeUnit.SECONDS);
            } catch (Throwable error) {
                log("WATCHDOG_ERR " + error);
            }
        }, 1500, 1500, TimeUnit.MILLISECONDS);
    }

    /** 监听系统主页/菜单硬键：即使触摸层拦截不到物理按键，也能在按下时收起覆盖页。 */
    private static void startHomeKeyListener() {
        if (homeKeyListener != null) return;
        try {
            ASLSystemAPI api = ASLSystemFactory.getSystemApi();
            if (api == null) { log("HOMEKEY_API_NULL"); return; }
            KeyAdapter listener = new KeyAdapter() {
                public void onPressed(int key) { onSystemKey(key, "pressed"); }
                public void onLongPressed(int key) { onSystemKey(key, "long"); }
            };
            api.addKeyListener(KeyListener.KEY_HOME, listener);
            api.addKeyListener(KeyListener.KEY_MENU, listener);
            api.addKeyListener(KeyListener.KEY_PREVIOUS, listener);
            homeKeyListener = listener;
            log("HOMEKEY_REGISTERED");
        } catch (Throwable error) {
            log("HOMEKEY_INIT_ERROR " + error);
        }
    }

    private static void onSystemKey(int key, String action) {
        if (page == null) return;
        log("SYSTEM_KEY " + action + " key=" + key);
        try {
            later(() -> {
                if (page != null) {
                    try { page.close(); } catch (Throwable error) { log("HOMEKEY_CLOSE_ERROR " + error); }
                    page = null;
                }
            });
        } catch (Throwable error) {
            log("HOMEKEY_POST_ERROR " + error);
        }
    }

    private static String verify(String filter, String iconUri) {
        CioIntent[] intents = service(CioDictionary.class).getCioIntentsByFilter(filter);
        CioIntent dvr = find(intents, INTENT);
        if (dvr == null || entry == null || dvr.getCioIntentId() != entry.getCioIntentId()
                || !dvr.isVisible() || !dvr.isAvailable())
            throw new IllegalStateException("DVR entry missing from active grid");
        return "MENU_REGISTERED id=" + entry.getCioIntentId()
                + " filter=" + filter + " icon=" + (iconUri != null);
    }

    private static String status() {
        CioIntent[] intents = service(CioDictionary.class).getCioIntentsByFilter(gridFilter());
        boolean inGrid = find(intents, INTENT) != null;
        return "STATUS owned=" + (entry != null && entry.isRegistered())
                + " grid=" + inGrid
                + " page=" + (page != null && page.isMounted());
    }

    private static final String[] OWN_VIEWS = { "DvrPanel.View", "DvrPanel.DockHome", "DvrPanel.DockNotif" };

    /**
     * 热更新：attach 新 jar 后由新版代码清理旧版（旧 CIO 条目 + 旧页面/热区），再注册新条目。
     * 清理不依赖旧版本实例的静态字段，直接按 Intent 名和 View 名在 HMI 里找，所以跨版本可用。
     */
    private static String reload(String jar) {
        if (page != null) { try { page.close(); } catch (Throwable ignored) {} page = null; }
        int closed = closeOwnViews();
        int unreg = unregisterOwnEntries();
        entry = null;
        if (find(service(CioDictionary.class).getCioIntents(ACTION), INTENT) != null)
            throw new IllegalStateException("Old entry still registered");
        String result = install(jar);
        log("HOT_RELOAD closedViews=" + closed + " unregistered=" + unreg + " result=" + result);
        return result;
    }

    /** 从 CIO 字典里找同名 Intent 并注销（旧版 agent 的静态 entry 在新类加载器里拿不到）。 */
    private static int unregisterOwnEntries() {
        int n = 0;
        CioIntent[] intents = service(CioDictionary.class).getCioIntents(ACTION);
        if (intents != null) for (CioIntent in : intents) {
            if (in == null || !INTENT.equals(in.getCioIntentName())) continue;
            if (in instanceof ContentInformationObject) {
                try {
                    ContentInformationObject cio = (ContentInformationObject) in;
                    if (cio.isRegistered()) { cio.unregister(); n++; }
                } catch (Throwable error) {
                    log("HOT_UNREG_ERR " + error);
                }
            }
        }
        return n;
    }

    /** 把上一版留在 ScreenAreaStage 上的页面/热区摘掉（按控件名识别，不依赖旧类）。 */
    private static int closeOwnViews() {
        int n = 0;
        try {
            Container st = stage();
            WidgetModel[] cur = st.getChildren();
            if (cur == null) return 0;
            List<WidgetModel> keep = new ArrayList<>();
            List<View> removed = new ArrayList<>();
            for (WidgetModel w : cur) {
                String name = w == null ? null : w.get_name();
                boolean own = false;
                for (String s : OWN_VIEWS) if (s.equals(name)) { own = true; break; }
                if (own) {
                    if (w instanceof View) removed.add((View) w);
                    n++;
                } else {
                    keep.add(w);
                }
            }
            if (n > 0) {
                for (View v : removed) { try { if (v.is_activated()) v.deActivate(); } catch (Throwable ignored) {} }
                st.setChildren(keep.toArray(new WidgetModel[0]));
                st.repaint();
                for (View v : removed) { try { v.deInit(); } catch (Throwable ignored) {} }
            }
        } catch (Throwable error) {
            log("HOT_VIEW_ERR " + error);
        }
        return n;
    }

    private static String cleanup() {
        if (page != null) { try { page.close(); } catch (Throwable ignored) {} page = null; }
        closeOwnViews();
        unregisterOwnEntries();
        if (entry != null) { try { if (entry.isRegistered()) entry.unregister(); } catch (Throwable ignored) {} }
        entry = null;
        if (find(service(CioDictionary.class).getCioIntents(ACTION), INTENT) != null)
            throw new IllegalStateException("Entry still registered");
        return "CLEAN menu=absent page=closed";
    }

    private static void hideOtherPanelViews() {
        try {
            Container st = stage();
            boolean changed = false;
            for (WidgetModel w : st.getChildren()) {
                String n = w == null ? null : w.get_name();
                if (n != null && n.startsWith("PluginManager.")) { w.set_visible(false); changed = true; }
            }
            if (changed) st.repaint();
        } catch (Throwable error) {
            log("HIDE_OTHER_ERR " + error);
        }
    }

    private static void openPage() {
        startHomeKeyListener();
        hideOtherPanelViews();
        // 页面已插入在系统浮层（通知/控制中心、泊车 OPS、弹窗）下面，不再隐藏整页让位，避免恢复时界面残影错乱。
        if (page != null) {
            if (page.isAttached()) { page.resumeVisible(); return; }
            page = null;
        }
        try {
            page = DvrPage.open(stage());
        } catch (Throwable error) {
            page = null;
            log("PAGE_ERROR " + error);
        }
    }
    private static Container stage() {
        DesktopManager desktop = service(DesktopManager.class);
        if (!(desktop instanceof DesktopManagerImpl) || ((DesktopManagerImpl) desktop).getScreen() == null)
            throw new IllegalStateException("Original HMI desktop is not ready");
        Container stage = findNamed((Container) ((DesktopManagerImpl) desktop).getScreen(), "ScreenAreaStage", 6);
        if (stage == null || !stage.is_visible()) throw new IllegalStateException("Original ScreenAreaStage is not ready");
        return stage;
    }

    private static String gridFilter() {
        ConfigurationManager configuration = service(ConfigurationManager.class);
        String name = configuration.isFeatureFlagSet(667) ? "DefaultSkodaSimpleGridMenuOrder" : "DefaultSimpleGridMenuOrder";
        if (configuration.getAppDefinitionDataProvider() != null) {
            for (CioFilterData data : configuration.getAppDefinitionDataProvider().getCioFilters()) {
                if (name.equals(data.getCioFilterName()) && data.getMode() == 1
                        && ACTION.equals(data.getCioIntentClassNameRef()) && USAGE.equals(data.getUsage())) {
                    return name;
                }
            }
        }
        throw new IllegalStateException("Active grid does not support dynamic MenuAction entries");
    }

    private static CioIntent find(CioIntent[] intents, String name) {
        if (intents != null) {
            for (CioIntent intent : intents) if (name.equals(intent.getCioIntentName())) return intent;
        }
        return null;
    }

    static Container findNamed(Container container, String name, int depth) {
        if (name.equals(container.get_name())) return container;
        if (depth > 0 && container.getChildren() != null) {
            for (WidgetModel child : container.getChildren()) {
                if (!(child instanceof Container)) continue;
                Container found = findNamed((Container) child, name, depth - 1);
                if (found != null) return found;
            }
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    static <T> T service(Class<T> type) {
        BundleContext context = ServiceManager.bundleContext;
        ServiceReference reference = context == null ? null : context.getServiceReference(type.getName());
        if (reference != null) {
            try {
                Object service = context.getService(reference);
                if (type.isInstance(service)) return (T) service;
            } finally {
                context.ungetService(reference);
            }
        }
        throw new IllegalStateException("Missing HMI service " + type.getSimpleName());
    }

    static void log(String message) {
        String line = "[DVR_PANEL] " + (System.currentTimeMillis() % 1000000) + " " + message;
        try {
            Files.write(Paths.get("/tmp/dvr-panel-agent.log"), (line + "\n").getBytes(StandardCharsets.UTF_8),
                    java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND);
        } catch (Exception ignored) {
        }
    }

    static void later(Runnable runnable) {
        WORKERS.schedule(() -> {
            try {
                ((Invoker) service(FrameworkEventDispatcher.class)).invoke(runnable);
            } catch (Throwable error) {
                System.err.println("DVR_PANEL DISPATCH_ERROR " + error);
            }
        }, 0, TimeUnit.MILLISECONDS);
    }

    // ---------- 诊断：离线查找白框（Canvas borderImage）定义所在资源 ----------

    private static final String[] BORDER_KEYS = { "borderImage", "CARLIFE_MAIN" };

    private static void scanBorderAsync() {
        WORKERS.execute(() -> {
            try {
                scanBorder();
            } catch (Throwable error) {
                log("BORDER_SCAN_ERR " + error);
            }
        });
    }

    private static void dumpClass(java.util.zip.ZipFile zip, java.util.zip.ZipEntry e) {
        try (java.io.InputStream in = zip.getInputStream(e)) {
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            byte[] b = new byte[8192];
            int n;
            while ((n = in.read(b)) > 0) out.write(b, 0, n);
            byte[] data = out.toByteArray();
            String b64 = java.util.Base64.getEncoder().encodeToString(data);
            log("BORDER_B64 " + e.getName() + " " + b64);
        } catch (Throwable error) {
            log("BORDER_B64_ERR " + e.getName() + " " + error);
        }
    }

    private static final boolean TEST_OPEN_CARLIFE = false;

    private static void verifyPatchedViewHandler() {
        try (java.util.zip.ZipFile zip = new java.util.zip.ZipFile("/vw/hmi/Resources/skin1/viewhandler.jar")) {
            java.util.zip.ZipEntry e = zip.getEntry("generated/de/vw/mib/appui/smartphoneintegration/internal/view/Cm_429C__0.class");
            if (e == null) { log("VIEWHANDLER_PATCH entry_missing"); return; }
            byte[] data;
            try (java.io.InputStream in = zip.getInputStream(e)) {
                java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                data = out.toByteArray();
            }
            byte[] patched = hexBytes("2a102ab600a1b60078b2005fb6007802b60077b2006cb60078");
            byte[] orig = hexBytes("2a102ab600a1b60078b2005fb6007803b60077b2006cb60078");
            boolean ok = indexOf(data, patched) >= 0;
            boolean old = indexOf(data, orig) >= 0;
            log("VIEWHANDLER_PATCH patched=" + ok + " original=" + old + " size=" + data.length + " jarLen=" + new java.io.File("/vw/hmi/Resources/skin1/viewhandler.jar").length());
        } catch (Throwable error) { log("VIEWHANDLER_PATCH_ERR " + error); }
    }

    private static byte[] hexBytes(String hex) {
        byte[] out = new byte[hex.length() / 2];
        for (int i = 0; i < out.length; i++) out[i] = (byte) Integer.parseInt(hex.substring(i * 2, i * 2 + 2), 16);
        return out;
    }

    private static int indexOf(byte[] data, byte[] pat) {
        outer: for (int i = 0; i <= data.length - pat.length; i++) {
            for (int j = 0; j < pat.length; j++) if (data[i + j] != pat[j]) continue outer;
            return i;
        }
        return -1;
    }

    private static void scanBorder() throws Exception {
        verifyPatchedViewHandler();
        listDir(Paths.get("/vw/hmi/Resources/skin0/Scenes"), 2, 0);
        java.io.File scenes = new java.io.File("/vw/hmi/Resources/skin0/Scenes");
        java.io.File[] dirs = scenes.listFiles();
        if (dirs != null) for (java.io.File d : dirs) {
            if (!d.isDirectory()) continue;
            java.io.File mcf = new java.io.File(d, "car_lhd.mcf");
            if (!mcf.isFile()) continue;
            try (java.io.InputStream in = new java.io.FileInputStream(mcf)) {
                byte[] head = new byte[64];
                int n = in.read(head);
                StringBuilder hex = new StringBuilder();
                for (int i = 0; i < n; i++) hex.append(String.format("%02x", head[i] & 0xff));
                log("MCF_HEAD " + d.getName() + " size=" + mcf.length() + " hex=" + hex);
            } catch (Throwable error) { log("MCF_ERR " + d.getName() + " " + error); }
        }
        log("MCF_DONE");
        if (TEST_OPEN_CARLIFE) {
            try {
                probeCarLifeRoot();
            } catch (Throwable error) {
                log("CARLIFE_ERR " + error + " cause=" + error.getCause());
            }
        }
    }

    /** 通过 OSGi 中的 AppFramework 管理器拿到各 App 的 AppMetaInfo，再向 smartphoneintegration 要 CARLIFE_MAIN 的 ViewHandler。 */
    private static void probeCarLifeRoot() throws Exception {
        BundleContext ctx = ServiceManager.bundleContext;
        if (ctx == null) { log("AF_CTX null"); return; }
        for (int wait = 0; wait < 30; wait++) {
            try { stage(); break; } catch (Throwable notReady) { Thread.sleep(1000); }
        }
        Object manager = null;
        ServiceReference[] refs = null;
        try { refs = ctx.getServiceReferences(null, null); } catch (Throwable ignored) {}
        if (refs == null) {
            ServiceReference single = ctx.getServiceReference("de.vw.mib.cio.app.framework.AppFrameworkInfoService");
            if (single != null) refs = new ServiceReference[] { single };
        }
        int n = refs == null ? 0 : refs.length;
        for (int i = 0; i < n && manager == null; i++) {
            Object svc = null;
            try { svc = ctx.getService(refs[i]); } catch (Throwable ignored) { continue; }
            if (svc == null) continue;
            String cn = svc.getClass().getName();
            if (cn.equals("de.vw.mib.app.framework.internal.p")) manager = svc;
        }
        log("AF_SERVICE refs=" + n + " manager=" + (manager != null));
        if (manager == null) return;
        Object fk = field(manager, "fk");
        if (!(fk instanceof java.util.Map)) { log("AF_FK " + fk); return; }
        java.util.Map<?, ?> apps = (java.util.Map<?, ?>) fk;
        final java.util.List<Object[]> candidates = new java.util.ArrayList<>();
        for (java.util.Map.Entry<?, ?> en : apps.entrySet()) {
            String appName = String.valueOf(call(en.getKey(), "getAppName"));
            if (appName.equals("SmartPhoneIntegration")) {
                candidates.add(new Object[] { appName, en.getKey(), en.getValue() });
                if (candidates.size() >= 1) break;
            }
        }
        StringBuilder cname = new StringBuilder();
        for (Object[] c : candidates) cname.append(' ').append(c[0]).append('@').append(System.identityHashCode(c[2]));
        log("AF_CANDIDATES count=" + candidates.size() + " ::" + cname);
        if (candidates.isEmpty()) return;
        FutureTask<String> task = new FutureTask<>(() -> {
            for (Object[] c : candidates) {
                Object meta = c[2];
                try {
                    Object provider = call(meta, "getViewHandlerProvider");
                    log("AF_TRY app=" + c[0] + " provider=" + (provider != null ? provider.getClass().getName() : "null"));
                    if (provider == null) continue;
                    try {
                        if (provider instanceof de.vw.mib.app.AppUIGate) {
                            log("AF_VIEWNAMES " + c[0] + " " + call(provider, "getViewNames", Boolean.FALSE));
                        }
                    } catch (Throwable e) { log("AF_VIEWNAMES_ERR " + e); }
                    ViewHandler vh = ((ViewHandlerProvider) provider).getViewHandler("Cm_429C");
                    log("AF_VH " + c[0] + " -> " + (vh != null ? vh.getClass().getName() : "null"));
                    if (vh == null) continue;
                    vh.create();
                    vh.setup();
                    vh.init(true);
                    ViewModel vm = vh.getView();
                    log("AF_CARLIFE_VIEW " + (vm != null ? vm.get_name() + " " + vm.get_x() + "," + vm.get_y() + " " + vm.get_width() + "x" + vm.get_height() + " visible=" + vm.is_visible() : "null"));
                    if (vm == null) continue;
                    dumpCanvas(vm, 0);
                    Container stage = stage();
                    Container host = (Container) stage.getScreen();
                    vm.set_x(stage.getAbsX() - host.getAbsX());
                    vm.set_y(stage.getAbsY() - host.getAbsY());
                    vm.set_width(stage.get_width());
                    vm.set_height(stage.get_height());
                    WidgetModel[] cur = host.getChildren();
                    java.util.List<WidgetModel> list = new java.util.ArrayList<>();
                    for (WidgetModel w : cur) if (w != vm) list.add(w);
                    list.add(vm);
                    host.setChildren(list.toArray(new WidgetModel[0]));
                    vm.set_visible(true);
                    try { vm.activate(); } catch (Throwable e) { log("AF_VM_ACTIVATE_ERR " + e); }
                    vm.invalidate();
                    log("AF_CARLIFE_MOUNTED children=" + host.getChildren().length);
                    return "MOUNTED";
                } catch (Throwable e) {
                    log("AF_TRY_ERR " + c[0] + " " + e + " cause=" + e.getCause());
                }
            }
            return "NOT_MOUNTED";
        });
        ((Invoker) service(FrameworkEventDispatcher.class)).invoke(task);
        log("AF_RESULT " + task.get(90, TimeUnit.SECONDS));
    }

    private static void dumpCanvas(WidgetModel w, int depth) {
        if (w == null || depth > 12) return;
        if (w instanceof de.vw.mib.widgets.models.CanvasModel) {
            de.vw.mib.widgets.models.CanvasModel c = (de.vw.mib.widgets.models.CanvasModel) w;
            Object img = c.get_borderImage();
            String imgInfo = "null";
            if (img != null) {
                try { imgInfo = String.valueOf(call(img, "getImageId")); } catch (Throwable e) { imgInfo = String.valueOf(img); }
            }
            log("AF_CANVAS name=" + c.get_name() + " bounds=" + c.getAbsX() + "," + c.getAbsY() + "," + c.get_width() + "," + c.get_height()
                    + " borderImageMode=" + c.get_borderImageMode() + " borderImage=" + imgInfo + " parent=" + (c.getParent() != null ? c.getParent().get_name() : "null"));
        }
        if (w instanceof Container) {
            WidgetModel[] kids = ((Container) w).getChildren();
            if (kids != null) for (WidgetModel k : kids) dumpCanvas(k, depth + 1);
        }
    }

    private static Object field(Object target, String name) throws Exception {
        Class<?> c = target.getClass();
        while (c != null) {
            try {
                java.lang.reflect.Field f = c.getDeclaredField(name);
                f.setAccessible(true);
                return f.get(target);
            } catch (NoSuchFieldException e) { c = c.getSuperclass(); }
        }
        throw new NoSuchFieldException(name);
    }

    private static Object call(Object target, String name, Object... args) throws Exception {
        for (java.lang.reflect.Method m : target.getClass().getMethods()) {
            if (!m.getName().equals(name) || m.getParameterTypes().length != args.length) continue;
            try {
                m.setAccessible(true);
                return m.invoke(target, args);
            } catch (IllegalArgumentException e) { /* try next overload */ }
        }
        throw new NoSuchMethodException(name);
    }

    private static void openCarLifeView() throws Exception {
        try {
            java.util.zip.ZipFile zf = new java.util.zip.ZipFile("/vw/hmi/Resources/skin1/viewhandler.jar");
            java.util.Enumeration<? extends java.util.zip.ZipEntry> en = zf.entries();
            StringBuilder names = new StringBuilder();
            int n = 0;
            while (en.hasMoreElements()) {
                String ne = en.nextElement().getName();
                if (ne.endsWith(".class") && (ne.contains("smartphoneintegration") || ne.contains("ViewHandler") || ne.contains("CARLIFE"))) {
                    if (n++ < 120) names.append(ne).append(",");
                }
            }
            zf.close();
            log("VH_JAR_ENTRIES n=" + n + " " + names);
        } catch (Throwable e) { log("VH_LIST_ERR " + e); }
        Object dm = service(DesktopManager.class);
        Object services = field(dm, "ldA");
        Object scl = call(services, "getSkinClassLoader");
        String[][] tries = {
            { "CARLIFE_MAIN", "generated.de.vw.mib.appui.smartphoneintegration." },
            { "CARLIFE_MAIN", "de.vw.mib.appui.smartphoneintegration." },
            { "CARLIFE_MAIN", "generated.de.vw.mib.appui.smartphoneintegration.internal." }
        };
        Object vh = null;
        for (String[] t : tries) {
            try {
                Object x = null;
                for (java.lang.reflect.Method m : scl.getClass().getMethods()) {
                    if (m.getName().equals("getViewHandler") && m.getParameterTypes().length == 2) { x = m.invoke(scl, t[0], t[1]); break; }
                }
                log("VH_TRY " + t[1] + " -> " + (x != null ? x.getClass().getName() : "null"));
                if (x != null) { vh = x; break; }
            } catch (Throwable e) { log("VH_TRY_ERR " + t[1] + " " + e); }
        }
        log("CARLIFE_VH " + (vh != null ? vh.getClass().getName() : "null"));
        if (vh == null) return;
        call(vh, "create");
        call(vh, "setup");
        call(vh, "init", Boolean.TRUE);
        call(vh, "activate");
        ViewModel vm = (ViewModel) call(vh, "getView");
        log("CARLIFE_VIEW " + (vm != null ? vm.get_name() + " w=" + vm.get_width() + " h=" + vm.get_height() : "null"));
        if (vm == null) return;
        Container host = (Container) stage().getScreen();
        WidgetModel[] cur = host.getChildren();
        WidgetModel[] next = java.util.Arrays.copyOf(cur, cur.length + 1);
        next[cur.length] = vm;
        host.setChildren(next);
        log("CARLIFE_MOUNTED children=" + next.length);
    }
    private static void listDir(Path dir, int maxDepth, int depth) {
        java.io.File[] list = dir.toFile().listFiles();
        if (list == null) return;
        StringBuilder sb = new StringBuilder();
        int shown = 0;
        for (java.io.File f : list) {
            if (shown++ >= 60) { sb.append(" ..."); break; }
            sb.append(' ').append(f.getName()).append(f.isDirectory() ? "/" : "(" + f.length() + ")");
        }
        log("BORDER_LS " + dir + " ::" + sb);
        if (depth < maxDepth) {
            for (java.io.File f : list) if (f.isDirectory() && !f.getName().startsWith(".")) listDir(f.toPath(), maxDepth, depth + 1);
        }
    }
    private static void scanDir(Path dir, int depth, int[] files, int[] hits) {
        if (depth > 8 || files[0] > 4000 || hits[0] > 120) return;
        java.io.File[] list = dir.toFile().listFiles();
        if (list == null) return;
        for (java.io.File f : list) {
            if (files[0] > 4000 || hits[0] > 120) return;
            String lower = f.getName().toLowerCase();
            if (f.isDirectory()) {
                scanDir(f.toPath(), depth + 1, files, hits);
                continue;
            }
            long len = f.length();
            if (len <= 0 || len > 64L * 1024 * 1024) continue;
            if (lower.endsWith(".png") || lower.endsWith(".jpg") || lower.endsWith(".jpeg") || lower.endsWith(".ttf") || lower.endsWith(".otf") || lower.endsWith(".ogg") || lower.endsWith(".wav") || lower.endsWith(".mp3") || lower.endsWith(".so")) continue;
            files[0]++;
            try {
                byte[] head = new byte[4];
                try (java.io.FileInputStream in = new java.io.FileInputStream(f)) {
                    int n = in.read(head);
                    if (n < 4) continue;
                }
                boolean zip = head[0] == 'P' && head[1] == 'K';
                if (zip) {
                    scanZip(f, hits);
                } else if (len <= 32L * 1024 * 1024) {
                    scanBytes(f.getAbsolutePath(), null, readAll(f), hits);
                }
            } catch (Throwable ignored) {
            }
        }
    }

    private static void scanZip(java.io.File f, int[] hits) {
        int count = 0;
        try (java.util.zip.ZipFile zip = new java.util.zip.ZipFile(f)) {
            java.util.Enumeration<? extends java.util.zip.ZipEntry> en = zip.entries();
            while (en.hasMoreElements() && hits[0] <= 120 && count < 30000) {
                java.util.zip.ZipEntry e = en.nextElement();
                count++;
                if (e.isDirectory() || e.getSize() <= 0 || e.getSize() > 12L * 1024 * 1024) continue;
                String name = e.getName().toLowerCase();
                if (name.endsWith(".png") || name.endsWith(".jpg") || name.endsWith(".jpeg") || name.endsWith(".ttf") || name.endsWith(".otf") || name.endsWith(".ogg") || name.endsWith(".wav") || name.endsWith(".mp3") || name.endsWith(".so")) continue;
                try (java.io.InputStream in = zip.getInputStream(e)) {
                    java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
                    byte[] b = new byte[8192];
                    int n;
                    while ((n = in.read(b)) > 0 && out.size() < 12 * 1024 * 1024) out.write(b, 0, n);
                    byte[] data = out.toByteArray();
                    if (indexOfBytes(data, "borderImage".getBytes(StandardCharsets.ISO_8859_1)) >= 0 || indexOfBytes(data, "CARLIFE_MAIN".getBytes(StandardCharsets.ISO_8859_1)) >= 0)
                        scanBytes(f.getAbsolutePath(), e.getName(), data, hits);
                } catch (Throwable ignored) {
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private static int indexOfBytes(byte[] data, byte[] pat) {
        outer:
        for (int i = 0; i <= data.length - pat.length; i++) {
            for (int j = 0; j < pat.length; j++) if (data[i + j] != pat[j]) continue outer;
            return i;
        }
        return -1;
    }
    private static byte[] readAll(java.io.File f) throws Exception {
        byte[] buf = new byte[(int) f.length()];
        try (java.io.FileInputStream in = new java.io.FileInputStream(f)) {
            int off = 0, n;
            while (off < buf.length && (n = in.read(buf, off, buf.length - off)) > 0) off += n;
        }
        return buf;
    }

    private static void scanBytes(String path, String entry, byte[] data, int[] hits) {
        String text = new String(data, StandardCharsets.ISO_8859_1);
        for (String key : BORDER_KEYS) {
            int idx = text.indexOf(key);
            if (idx < 0) continue;
            hits[0]++;
            int start = Math.max(0, idx - 220), end = Math.min(text.length(), idx + 260);
            String snip = text.substring(start, end).replace('\n', ' ').replace('\r', ' ').replaceAll("\\s+", " ");
            if (snip.length() > 420) snip = snip.substring(0, 420);
            log("BORDER_HIT key=" + key + " file=" + path + (entry == null ? "" : "!" + entry) + " :: " + snip);
        }
    }
}