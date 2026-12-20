package dvr28;

import java.lang.instrument.Instrumentation;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

/**
 * 本地 bench 虚拟机用的启动入口（-javaagent:/tmp/dvr-agent.jar=/tmp/dvr-agent.jar）。
 * 真车上不走这里，仍由 Launcher attach 调 DvrAgent.agentmain。
 */
public final class DvrPremain {
    private DvrPremain() {}

    public static void premain(String args, Instrumentation inst) {
        final String jar = args == null || args.isEmpty() ? "/tmp/dvr-agent.jar" : args;
        Thread t = new Thread(() -> {
            Path reply = Paths.get("/tmp/dvr-reply.txt");
            for (int attempt = 1; attempt <= 240; attempt++) {
                try { Files.deleteIfExists(reply); } catch (Exception ignored) {}
                try {
                    DvrAgent.agentmain("install\n" + reply + "\n" + jar);
                } catch (Throwable error) {
                    DvrAgent.log("PREMAIN_SUBMIT_ERROR " + error);
                }
                for (int k = 0; k < 40 && !Files.exists(reply); k++) {
                    try { Thread.sleep(100); } catch (InterruptedException ie) { return; }
                }
                if (Files.exists(reply)) {
                    String result;
                    try {
                        result = new String(Files.readAllBytes(reply), StandardCharsets.UTF_8).trim();
                    } catch (Exception error) {
                        result = "";
                    }
                    DvrAgent.log("PREMAIN_INSTALL_TRY " + attempt + " -> " + result);
                    if (result.startsWith("MENU_REGISTERED")) return;
                }
                try { Thread.sleep(1500); } catch (InterruptedException ie) { return; }
            }
            DvrAgent.log("PREMAIN_GAVE_UP");
        }, "DvrPremain");
        t.setDaemon(true);
        t.start();
    }
}