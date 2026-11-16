package ca.yorku.eecs3311.huntassist.testing.browser;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLEncoder;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import static org.assertj.core.api.Assertions.assertThat;

@EnabledIfSystemProperty(named="huntassist.browser.tests", matches="true")
class StoredFormBrowserTest {
    @Test void requiresLaterStoredExecutionAndContainsRedirectsAndTokens() throws Exception {
        var values = new ConcurrentHashMap<String,String>();
        var writes = new ConcurrentHashMap<String,AtomicInteger>();
        AtomicInteger outsideRequests = new AtomicInteger();
        HttpServer outside = HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        outside.createContext("/", e->{outsideRequests.incrementAndGet();e.sendResponseHeaders(204,-1);e.close();});
        outside.start();
        HttpServer site = HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        site.createContext("/", e->{
            try(e) {
                String path=e.getRequestURI().getPath();
                String body="<form method='post' action='"+path+"'><input type='hidden' name='csrf' value='live-private-token'>"
                        +"<label>Message<textarea name='message'></textarea></label><button>Post</button></form>";
                if(e.getRequestMethod().equals("POST")) {
                    writes.computeIfAbsent(path,k->new AtomicInteger()).incrementAndGet();
                    String encoded=new String(e.getRequestBody().readAllBytes(),StandardCharsets.UTF_8);
                    Map<String,String> fields=new java.util.HashMap<>();
                    for(String item:encoded.split("&")) { String[] pair=item.split("=",2); fields.put(pair[0],URLDecoder.decode(pair.length>1?pair[1]:"",StandardCharsets.UTF_8)); }
                    if(!"live-private-token".equals(fields.get("csrf"))) {e.sendResponseHeaders(403,-1);return;}
                    String message=fields.get("message");
                    if(path.equals("/stored") || path.equals("/escaped")) {
                        values.put(path,message); e.getResponseHeaders().set("Location",path);
                        e.sendResponseHeaders(303,-1);return;
                    }
                    if(path.equals("/offsite") || path.equals("/echo-url")) {
                        e.getResponseHeaders().set("Location",path.equals("/offsite")
                                ? "http://127.0.0.1:"+outside.getAddress().getPort()+"/"
                                : "/echo-url?q="+URLEncoder.encode(message,StandardCharsets.UTF_8));
                        e.sendResponseHeaders(303,-1);return;
                    }
                    body+=message; // Immediate reflected execution must never count as stored.
                } else {
                    String saved=values.getOrDefault(path,"");
                    body+=path.equals("/escaped")?saved.replace("&","&amp;").replace("<","&lt;").replace(">","&gt;"):saved;
                }
                byte[] bytes=("<!doctype html><main>"+body+"</main>").getBytes(StandardCharsets.UTF_8);
                e.getResponseHeaders().set("Content-Type","text/html; charset=UTF-8");
                e.sendResponseHeaders(200,bytes.length);e.getResponseBody().write(bytes);
            }
        });
        site.start();
        try {
            URI base=URI.create("http://127.0.0.1:"+site.getAddress().getPort());
            var browser=new BrowserProbeExecutor(System.getenv("HUNTASSIST_BROWSER"));
            for(String path:new String[]{"/stored","/escaped","/reflected","/offsite","/echo-url"}) {
                URI target=base.resolve(path); String nonce=UUID.randomUUID().toString().replace("-","");
                String payload="<svg onload=\"window.__huntassistProof('"+nonce+"')\"></svg>";
                var result=browser.probeForm(target,target,0,BrowserPageInspector.formFingerprint(target,target,0,"message",true),
                        "message",nonce,payload,true,EphemeralBrowserSession.empty(),u->u.getPort()==base.getPort());
                assertThat(result.executionObserved()).as(path+": "+result.diagnostics()).isEqualTo(path.equals("/stored"));
                assertThat(writes.get(path).get()).isEqualTo(1);
                assertThat(result.responseExcerpt()+result.domExcerpt()).doesNotContain("live-private-token");
                if(path.equals("/stored")) assertThat(result.diagnostics()).anyMatch(s->s.startsWith("Stored readback: GET"));
                if(path.equals("/offsite") || path.equals("/echo-url")) assertThat(result.blockedRequests()).isPositive();
            }
            assertThat(outsideRequests.get()).isZero();
        } finally {site.stop(0);outside.stop(0);}
    }
}
