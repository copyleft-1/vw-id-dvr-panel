package dvr35;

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
    // 热加载后新版类加载器会重新执行静态初始化；线程池统一放到 JVM 级 Properties 里复用，避免每次热更新都留下旧线程和旧类加载器
    static ScheduledExecutorService sharedScheduled(String key, String threadName) {
        synchronized (System.getProperties()) {
            Object existing = System.getProperties().get(key);
            if (existing instanceof ScheduledExecutorService) return (ScheduledExecutorService) existing;
            ScheduledExecutorService ex = Executors.newSingleThreadScheduledExecutor(r -> {
                Thread t = new Thread(r, threadName);
                t.setDaemon(true);
                return t;
            });
            System.getProperties().put(key, ex);
            return ex;
        }
    }

    static java.util.concurrent.ExecutorService sharedSingle(String key, String threadName) {
        synchronized (System.getProperties()) {
            Object existing = System.getProperties().get(key);
            if (existing instanceof java.util.concurrent.ExecutorService) return (java.util.concurrent.ExecutorService) existing;
            java.util.concurrent.ExecutorService ex = Executors.newSingleThreadExecutor(r -> {
                Thread t = new Thread(r, threadName);
                t.setDaemon(true);
                return t;
            });
            System.getProperties().put(key, ex);
            return ex;
        }
    }

    private static final ScheduledExecutorService WORKERS = sharedScheduled("dvr.agent.worker.v71", "DvrPanel");
    private static ContentInformationObject entry;
    private static final Object LOG_LOCK = new Object();
    private static DvrPage page;
    private static KeyAdapter homeKeyListener;
    private static String baseDir = "";
    private static final Path HIDE_FLAG = Paths.get("/data/control-panel/native-dvr.hidden");
    private static final String VISIBILITY_WATCHER_PROP = "dvr.visibilityWatcher";
    private static final String VISIBILITY_SERVER_PROP = "dvr.visibilityServer";
    private static java.net.ServerSocket visibilityServer;
    private static Boolean lastNativeHidden;
    private static String installedJar = "";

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
            default: throw new IllegalArgumentException("Unknown operation " + op);
        }
    }

    private static String install(String jar) {
        cleanupLegacyWatchers();
        CioDictionary dictionary = service(CioDictionary.class);
        String filter = gridFilter();
        CioIntent[] grid = dictionary.getCioIntentsByFilter(filter);
        if (grid == null || grid.length == 0) throw new IllegalStateException("Original app grid is not ready");
        installedJar = jar;
        Path icon = Paths.get(jar).resolveSibling("dvr.png");
        baseDir = Paths.get(jar).toAbsolutePath().getParent().toString();
        if (!Files.isRegularFile(icon)) throw new IllegalStateException("DVR icon is missing");
        String iconUri = icon.toUri().toASCIIString();
        boolean hidden = Files.exists(HIDE_FLAG);
        lastNativeHidden = Boolean.valueOf(hidden);
        startVisibilityWatcher();
        startHomeKeyListener();
        if (hidden) {
            if (entry != null && entry.isRegistered()) {
                ContentInformationObject old = entry;
                entry = null;
                old.unregister();
            }
            return hiddenResult(filter, iconUri);
        }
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
        // 不启用 watchdog：HMI 自己切主菜单/设置向导时由 HMI 接管屏幕，避免把页面反复顶回来
        return verify(filter, iconUri);
    }

    private static String hiddenResult(String filter, String iconUri) {
        return "MENU_REGISTERED" + (entry != null ? " id=" + entry.getCioIntentId() : "")
                + " filter=" + filter + " icon=" + (iconUri != null) + " hidden=true";
    }

    /** 清理旧版本留下的轮询/监听资源，避免热更新后旧逻辑继续跑。 */
    private static void cleanupLegacyWatchers() {
        try {
            for (String key : new String[]{"dvr.agent.worker", "dvr.agent.worker.v70"}) {
                Object old = System.getProperties().get(key);
                if (old instanceof ScheduledExecutorService && old != WORKERS) {
                    ScheduledExecutorService ex = (ScheduledExecutorService) old;
                    try { ((java.util.concurrent.ScheduledThreadPoolExecutor) ex).setContinueExistingPeriodicTasksAfterShutdownPolicy(false); } catch (Throwable ignored) {}
                    try { ((java.util.concurrent.ScheduledThreadPoolExecutor) ex).setExecuteExistingDelayedTasksAfterShutdownPolicy(false); } catch (Throwable ignored) {}
                    ex.shutdownNow();
                }
            }
            Object watcher = System.getProperties().get(VISIBILITY_WATCHER_PROP);
            if (watcher instanceof java.util.concurrent.Future) {
                try { ((java.util.concurrent.Future<?>) watcher).cancel(true); } catch (Throwable ignored) {}
            }
            if (watcher instanceof java.nio.file.WatchService) {
                try { ((java.nio.file.WatchService) watcher).close(); } catch (Throwable ignored) {}
            }
        } catch (Throwable ignored) {}
    }

    /** 网页端 Control Panel 写入 flag 后通过本地 TCP 直接通知，立即切换显隐；不做轮询。 */
    private static void startVisibilityWatcher() {
        try {
            if (visibilityServer != null && !visibilityServer.isClosed()) return;
            Object old = System.getProperties().get(VISIBILITY_SERVER_PROP);
            if (old instanceof java.net.ServerSocket) {
                try { ((java.net.ServerSocket) old).close(); } catch (Throwable ignored) {}
            }
            final java.net.ServerSocket server = new java.net.ServerSocket(18082, 5, java.net.InetAddress.getByName("127.0.0.1"));
            visibilityServer = server;
            System.getProperties().put(VISIBILITY_SERVER_PROP, server);
            Thread thread = new Thread(() -> {
                while (true) {
                    try (java.net.Socket socket = server.accept()) {
                        try {
                            socket.setSoTimeout(300);
                            byte[] buf = new byte[64];
                            socket.getInputStream().read(buf);
                        } catch (Throwable ignored) {}
                    } catch (Throwable error) {
                        if (server.isClosed()) return;
                        log("NATIVE_NOTIFY_ERROR " + error);
                        continue;
                    }
                    boolean hidden = Files.exists(HIDE_FLAG);
                    later(() -> applyNativeVisibility(hidden));
                }
            }, "DvrVisibilityNotify");
            thread.setDaemon(true);
            thread.start();
            boolean now = Files.exists(HIDE_FLAG);
            if (lastNativeHidden != null && lastNativeHidden.booleanValue() != now) {
                later(() -> applyNativeVisibility(now));
            }
        } catch (Throwable error) {
            log("NATIVE_NOTIFY_INIT_ERROR " + error);
        }
    }

    private static void applyNativeVisibility(boolean hidden) {
        try {
            if (lastNativeHidden != null && lastNativeHidden.booleanValue() == hidden) return;
            if (hidden) {
                if (page != null) {
                    try { page.close(); } catch (Throwable ignored) {}
                    page = null;
                }
                if (entry != null) {
                    ContentInformationObject old = entry;
                    entry = null;
                    if (old.isRegistered()) old.unregister();
                }
                lastNativeHidden = Boolean.TRUE;
                log("NATIVE_VISIBILITY hidden=true");
            } else {
                if (entry == null || !entry.isRegistered()) {
                    if (installedJar.isEmpty()) return;
                    String result = install(installedJar);
                    log("NATIVE_VISIBILITY hidden=false " + result);
                } else {
                    lastNativeHidden = Boolean.FALSE;
                    entry.setAvailable(true);
                    entry.setVisible(true);
                    log("NATIVE_VISIBILITY hidden=false");
                }
            }
        } catch (Throwable error) {
            log("NATIVE_VISIBILITY_APPLY_ERROR " + error);
        }
    }

    /** 监听系统主页/菜单硬键：即使触摸层拦截不到物理按键，也能在按下时收起覆盖页。 */
    private static final String HOME_ACTION_PROP = "dvr.homeCloseAction";
    private static final String HOME_LISTENER_PROP = "dvr.homeListenerInstalled";

    private static void startHomeKeyListener() {
        System.getProperties().put(HOME_ACTION_PROP, (Runnable) () -> {
            if (page != null) {
                try { page.close(); } catch (Throwable error) { log("HOMEKEY_CLOSE_ERROR " + error); }
                page = null;
            }
        });
        if (homeKeyListener != null) return;
        if ("1".equals(System.getProperties().get(HOME_LISTENER_PROP))) return;
        try {
            ASLSystemAPI api = ASLSystemFactory.getSystemApi();
            if (api == null) { log("HOMEKEY_API_NULL"); return; }
            KeyAdapter listener = new KeyAdapter() {
                public void onPressed(int key) { dispatchHomeKey(key, "pressed"); }
                public void onLongPressed(int key) { dispatchHomeKey(key, "long"); }
            };
            api.addKeyListener(KeyListener.KEY_HOME, listener);
            api.addKeyListener(KeyListener.KEY_MENU, listener);
            api.addKeyListener(KeyListener.KEY_PREVIOUS, listener);
            homeKeyListener = listener;
            System.getProperties().put(HOME_LISTENER_PROP, "1");
            log("HOMEKEY_REGISTERED");
        } catch (Throwable error) {
            log("HOMEKEY_INIT_ERROR " + error);
        }
    }

    private static void dispatchHomeKey(int key, String action) {
        try {
            Object r = System.getProperties().get(HOME_ACTION_PROP);
            if (!(r instanceof Runnable)) return;
            log("SYSTEM_KEY " + action + " key=" + key);
            later(() -> {
                try {
                    Object latest = System.getProperties().get(HOME_ACTION_PROP);
                    if (latest instanceof Runnable) ((Runnable) latest).run();
                } catch (Throwable error) { log("HOMEKEY_CLOSE_ERROR " + error); }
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
            // 原生插件页实际挂在 Screen 根容器下（stage.getScreen()），也要覆盖检查，避免旧页只是被盖住却仍可见/继续轮询
            Container root = (Container) st.getScreen();
            if (root != null && root != st && root.getChildren() != null) {
                for (WidgetModel w : root.getChildren()) {
                    String n = w == null ? null : w.get_name();
                    if (n != null && n.startsWith("PluginManager.")) { w.set_visible(false); changed = true; }
                }
            }
            if (st.getChildren() != null) {
                for (WidgetModel w : st.getChildren()) {
                    String n = w == null ? null : w.get_name();
                    if (n != null && n.startsWith("PluginManager.")) { w.set_visible(false); changed = true; }
                }
            }
            if (changed) {
                if (root != null && root != st) root.repaint();
                st.repaint();
            }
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
        synchronized (LOG_LOCK) {
            try {
                Path log = Paths.get("/tmp/dvr-panel-agent.log");
                try {
                    if (Files.size(log) > 512 * 1024) {
                        Files.move(log, Paths.get("/tmp/dvr-panel-agent.log.old"),
                                java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                    }
                } catch (Exception ignored) {
                }
                Files.write(log, (line + "\n").getBytes(StandardCharsets.UTF_8),
                        java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND);
            } catch (Exception ignored) {
            }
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

}