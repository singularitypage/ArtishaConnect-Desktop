import com.artisha.connect.*;
import java.net.*;
import java.nio.file.*;
import java.util.*;

/** Manual smoke probe: starts bundled sing-box with a synthetic direct outbound, tests mixed
 *  proxy + Clash API, then disconnects and verifies system proxy restore. Not part of the app. */
public final class EngineSmoke {
    public static void main(String[] args) throws Exception {
        Path dir = Files.createTempDirectory("artisha-engine-smoke-");
        Store store = new Store(dir);
        Models.Profile p = new Models.Profile();
        p.id = "direct-smoke"; p.name = "Direct smoke"; p.type = "direct"; p.server = "127.0.0.1"; p.port = 1; p.subscriptionId = "smoke";
        Map<String, Object> out = new LinkedHashMap<>(); out.put("type", "direct"); out.put("tag", "direct-smoke"); p.outbound = out;
        Models.Subscription sub = new Models.Subscription(); sub.id = "smoke"; sub.title = "Smoke"; sub.local = true; sub.updatedAt = System.currentTimeMillis(); sub.profiles.add(p);
        store.data.subscriptions.add(sub); store.data.settings.selectedProfileId = p.id; store.data.settings.blockAds = false;
        store.save();
        Engine engine = new Engine(store);
        engine.connect();
        System.out.println("PHASE_AFTER_CONNECT=" + engine.phase() + " ERROR=" + engine.error());
        if (engine.phase() != Engine.Phase.CONNECTED) { System.exit(2); }
        // HTTP through local mixed proxy
        Proxy proxy = new Proxy(Proxy.Type.HTTP, new InetSocketAddress("127.0.0.1", engine.mixedPort));
        HttpURLConnection c = (HttpURLConnection) new URL("http://example.com/").openConnection(proxy);
        c.setConnectTimeout(4000); c.setReadTimeout(6000); c.setRequestProperty("User-Agent", "ArtishaConnectSmoke/1.0");
        int code = c.getResponseCode();
        System.out.println("HTTP_VIA_PROXY=" + code);
        c.disconnect();
        Thread.sleep(1500);
        System.out.println("CLASH_TOTAL down=" + engine.downloadTotal() + " up=" + engine.uploadTotal());
        System.out.println("PROXY_BACKUP_EXISTS=" + Files.exists(dir.resolve("system-proxy-backup.json")));
        engine.disconnect();
        System.out.println("PHASE_AFTER_DISCONNECT=" + engine.phase() + " BACKUP_AFTER=" + Files.exists(dir.resolve("system-proxy-backup.json")));
        System.exit(code == 200 ? 0 : 3);
    }
}
