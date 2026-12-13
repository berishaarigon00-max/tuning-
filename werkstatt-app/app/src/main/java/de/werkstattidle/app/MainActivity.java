package de.werkstattidle.app;

import android.app.Activity;
import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.view.WindowInsets;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;

import com.android.billingclient.api.AcknowledgePurchaseParams;
import com.android.billingclient.api.BillingClient;
import com.android.billingclient.api.BillingClientStateListener;
import com.android.billingclient.api.BillingFlowParams;
import com.android.billingclient.api.BillingResult;
import com.android.billingclient.api.ConsumeParams;
import com.android.billingclient.api.PendingPurchasesParams;
import com.android.billingclient.api.ProductDetails;
import com.android.billingclient.api.Purchase;
import com.android.billingclient.api.PurchasesUpdatedListener;
import com.android.billingclient.api.QueryProductDetailsParams;
import com.android.billingclient.api.QueryPurchasesParams;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Werkstatt-Idle als App: das Spiel läuft als HTML in einer WebView (assets/index.html),
 * Käufe laufen über Google Play Billing.
 *
 * Ablauf eines Kaufs: Spiel ruft WerkstattBilling.buy(id) → Google-Play-Dialog → onPurchasesUpdated →
 * window.werkstattPurchase(id, token) schreibt die Diamanten gut (jedes Token nur einmal) →
 * danach wird der Kauf bei Google verbraucht (Diamanten) bzw. bestätigt (Starterpaket).
 * Unbestätigte Käufe erstattet Google nach 3 Tagen automatisch – deshalb wird erst NACH der Gutschrift bestätigt.
 */
public class MainActivity extends Activity implements PurchasesUpdatedListener {
    static final List<String> PRODUCTS = Arrays.asList("diamonds_100", "diamonds_550", "diamonds_1200", "diamonds_2500", "starter_pack");
    static final String ONE_TIME = "starter_pack";

    private WebView web;
    private BillingClient billing;
    private final Map<String, ProductDetails> details = new ConcurrentHashMap<>();
    private volatile String pricesJson = "{}";
    private volatile boolean pageReady = false, billingReady = false;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.parseColor("#1A1C1E"));
        web = new WebView(this);
        web.setBackgroundColor(Color.parseColor("#1A1C1E"));
        WebSettings ws = web.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        ws.setAllowFileAccess(false);
        ws.setAllowContentAccess(false);
        ws.setTextZoom(100);
        ws.setCacheMode(WebSettings.LOAD_NO_CACHE);
        web.setOverScrollMode(View.OVER_SCROLL_NEVER);
        web.addJavascriptInterface(new Bridge(), "WerkstattBilling");
        web.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                return !r.getUrl().toString().startsWith("file:///android_asset/");   // nur das Spiel selbst
            }
            @Override public void onPageFinished(WebView v, String url) {
                pageReady = true;
                pushPrices();
                checkOpenPurchases();
            }
        });
        root.addView(web, new FrameLayout.LayoutParams(-1, -1));
        setContentView(root);
        // Android 15+: Inhalt läuft unter Status- und Navigationsleiste → Abstand selbst setzen
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets i = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                v.setPadding(i.left, i.top, i.right, i.bottom);
            } else {
                v.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
                        insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
            }
            return insets;
        });
        web.loadUrl("file:///android_asset/index.html");
        setupBilling();
    }

    // ---------- Google Play Billing ----------

    private void setupBilling() {
        billing = BillingClient.newBuilder(this)
                .setListener(this)
                .enablePendingPurchases(PendingPurchasesParams.newBuilder().enableOneTimeProducts().build())
                .enableAutoServiceReconnection()
                .build();
        billing.startConnection(new BillingClientStateListener() {
            @Override public void onBillingSetupFinished(BillingResult r) {
                if (r.getResponseCode() != BillingClient.BillingResponseCode.OK) return;
                billingReady = true;
                queryProducts();
                checkOpenPurchases();
            }
            @Override public void onBillingServiceDisconnected() { billingReady = false; }
        });
    }

    private void queryProducts() {
        List<QueryProductDetailsParams.Product> list = new ArrayList<>();
        for (String id : PRODUCTS) list.add(QueryProductDetailsParams.Product.newBuilder()
                .setProductId(id).setProductType(BillingClient.ProductType.INAPP).build());
        billing.queryProductDetailsAsync(QueryProductDetailsParams.newBuilder().setProductList(list).build(), (r, result) -> {
            if (r.getResponseCode() != BillingClient.BillingResponseCode.OK) return;
            JSONObject prices = new JSONObject();
            for (ProductDetails pd : result.getProductDetailsList()) {
                details.put(pd.getProductId(), pd);
                ProductDetails.OneTimePurchaseOfferDetails o = pd.getOneTimePurchaseOfferDetails();
                if (o != null) try { prices.put(pd.getProductId(), o.getFormattedPrice()); } catch (Exception ignored) { }
            }
            pricesJson = prices.toString();
            pushPrices();
        });
    }

    private void buy(String productId) {
        ProductDetails pd = details.get(productId);
        if (!billingReady || pd == null) {
            message(billingReady ? "Dieser Artikel ist gerade nicht verfügbar." : "Google Play ist nicht erreichbar. Bitte später nochmal versuchen.");
            return;
        }
        BillingFlowParams.ProductDetailsParams p = BillingFlowParams.ProductDetailsParams.newBuilder().setProductDetails(pd).build();
        billing.launchBillingFlow(this, BillingFlowParams.newBuilder().setProductDetailsParamsList(Arrays.asList(p)).build());
    }

    @Override
    public void onPurchasesUpdated(BillingResult r, List<Purchase> purchases) {
        int code = r.getResponseCode();
        if (code == BillingClient.BillingResponseCode.OK && purchases != null) { for (Purchase p : purchases) handle(p); }
        else if (code == BillingClient.BillingResponseCode.ITEM_ALREADY_OWNED) checkOpenPurchases();
        else if (code != BillingClient.BillingResponseCode.USER_CANCELED) message("Kauf nicht möglich (" + code + ").");
    }

    /** Käufe, die noch nicht verbraucht/bestätigt sind (z. B. App wurde während des Kaufs geschlossen). */
    private void checkOpenPurchases() {
        if (!pageReady || !billingReady) return;
        billing.queryPurchasesAsync(QueryPurchasesParams.newBuilder().setProductType(BillingClient.ProductType.INAPP).build(), (r, list) -> {
            if (r.getResponseCode() == BillingClient.BillingResponseCode.OK) for (Purchase p : list) handle(p);
        });
    }

    private void handle(Purchase p) {
        if (p.getPurchaseState() == Purchase.PurchaseState.PENDING) { message("Zahlung ausstehend – die Diamanten kommen, sobald sie bestätigt ist."); return; }
        if (p.getPurchaseState() != Purchase.PurchaseState.PURCHASED) return;
        for (String id : p.getProducts()) {
            if (ONE_TIME.equals(id) && p.isAcknowledged()) {
                grant(id, p.getPurchaseToken(), granted -> { });          // z. B. neues Gerät: Starterpaket wiederherstellen
                continue;
            }
            grant(id, p.getPurchaseToken(), granted -> {
                if (!granted) return;                                  // Spiel war nicht bereit → später erneut
                if (ONE_TIME.equals(id)) {
                    billing.acknowledgePurchase(AcknowledgePurchaseParams.newBuilder().setPurchaseToken(p.getPurchaseToken()).build(), res -> { });
                } else {
                    billing.consumeAsync(ConsumeParams.newBuilder().setPurchaseToken(p.getPurchaseToken()).build(), (res, token) -> { });
                }
            });
        }
    }

    interface Done { void run(boolean granted); }

    /** Schreibt den Kauf im Spiel gut. granted = true, wenn das Spiel den Kauf kennt (neu oder schon früher gutgeschrieben). */
    private void grant(String id, String token, Done done) {
        runOnUiThread(() -> web.evaluateJavascript(
                "(function(){if(!window.werkstattPurchase)return 'wait';window.werkstattPurchase(" + JSONObject.quote(id) + "," + JSONObject.quote(token) + ");return 'ok';})()",
                v -> done.run(v != null && v.contains("ok"))));
    }

    private void pushPrices() {
        if (!pageReady) return;
        runOnUiThread(() -> web.evaluateJavascript("window.werkstattPricesChanged&&werkstattPricesChanged()", null));
    }

    private void message(String m) {
        runOnUiThread(() -> web.evaluateJavascript("window.werkstattBillingMessage&&werkstattBillingMessage(" + JSONObject.quote(m) + ")", null));
    }

    /** Vom Spiel aus aufrufbar als window.WerkstattBilling.* */
    class Bridge {
        @JavascriptInterface public void buy(String productId) { runOnUiThread(() -> MainActivity.this.buy(productId)); }
        @JavascriptInterface public String prices() { return pricesJson; }
        @JavascriptInterface public void restore() { runOnUiThread(MainActivity.this::checkOpenPurchases); }
    }

    // ---------- Lebenszyklus: Spielstand sichern, Offline-Ertrag beim Zurückkommen ----------

    @Override protected void onPause() {
        if (pageReady) web.evaluateJavascript("window.werkstattSave&&werkstattSave()", null);
        web.onPause();
        super.onPause();
    }

    @Override protected void onResume() {
        super.onResume();
        web.onResume();
        if (pageReady) {
            web.evaluateJavascript("window.werkstattResume&&werkstattResume()", null);
            checkOpenPurchases();
        }
    }

    @Override protected void onDestroy() {
        if (billing != null) billing.endConnection();
        web.destroy();
        super.onDestroy();
    }
}
