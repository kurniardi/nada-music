package id.nada.music;

import android.app.Activity;
import android.os.Bundle;
import android.webkit.CookieManager;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;

/**
 * A service's own sign-in page in a WebView. Once it lands on the service's site with a
 * signed-in session, its cookies go to the Rust side (login.result, read by login.rs) and
 * the page closes. Closing it first says "cancelled".
 */
public class LoginActivity extends Activity {
    private boolean answered;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        String home = getIntent().getStringExtra("home");
        String name = getIntent().getStringExtra("cookie");
        boolean all = getIntent().getBooleanExtra("all", true);
        WebView web = new WebView(this);
        web.getSettings().setJavaScriptEnabled(true);
        web.getSettings().setDomStorageEnabled(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true);
        web.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView view, String url) {
                if (answered || !url.startsWith(home)) {
                    return;
                }
                // HttpOnly ones included. Landing there signed out has no session cookie.
                String cookies = CookieManager.getInstance().getCookie(home);
                if (cookies == null) {
                    return;
                }
                for (String c : cookies.split("; ")) {
                    if (c.startsWith(name + "=")) {
                        answer("cookie " + (all ? cookies : c.substring(name.length() + 1)));
                        finish();
                        return;
                    }
                }
            }
        });
        // Clear of the status bar, the navigation bar and the keyboard.
        FrameLayout frame = new FrameLayout(this);
        frame.setFitsSystemWindows(true);
        frame.addView(web);
        setContentView(frame);
        web.loadUrl(getIntent().getStringExtra("start"));
    }

    @Override
    protected void onDestroy() {
        answer("cancelled");
        super.onDestroy();
    }

    /** Once: written beside its place and moved there, so it's never read half written. */
    private void answer(String line) {
        if (answered) {
            return;
        }
        answered = true;
        try {
            File tmp = new File(getFilesDir(), "login.result.tmp");
            Files.write(tmp.toPath(), (line + "\n").getBytes(StandardCharsets.UTF_8));
            Files.move(tmp.toPath(), new File(getFilesDir(), "login.result").toPath(), StandardCopyOption.REPLACE_EXISTING);
        } catch (Exception e) {
            // Nothing to tell it with: the Rust side keeps waiting until the next sign-in.
        }
    }
}
