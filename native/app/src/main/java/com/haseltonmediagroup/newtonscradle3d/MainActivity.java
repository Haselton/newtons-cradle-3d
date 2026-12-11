package com.haseltonmediagroup.newtonscradle3d;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.accessibility.AccessibilityManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.badlogic.gdx.backends.android.AndroidApplication;
import com.badlogic.gdx.backends.android.AndroidApplicationConfiguration;
import com.google.android.gms.ads.*;
import com.google.android.ump.*;

public class MainActivity extends AndroidApplication implements NewtonsCradleGame.PlatformBridge {
    private static final int IVORY = 0xfff6ecdb, BRASS = 0xffc8a16d, INK = 0xff241e19;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable fade = this::hidePanel;
    private final Runnable retry = this::loadBanner;
    private NewtonsCradleGame game;
    private FrameLayout root, adSlot;
    private LinearLayout panel, settings;
    private Button pause, sound, vibration, lens, privacy, more, reveal;
    private SharedPreferences preferences;
    private Vibrator vibrator;
    private volatile boolean haptics;
    private boolean audible, closeUp, paused, expanded, swinging, foreground;
    private long lastImpact;
    private int bottomInset, topInset, adWidth, failures;
    private boolean sdkStarting, sdkReady;
    private ConsentInformation consent;
    private AdView banner;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        preferences = getSharedPreferences("desk", MODE_PRIVATE);
        audible = preferences.getBoolean("sound", true);
        haptics = preferences.getBoolean("haptics", true);
        closeUp = preferences.getBoolean("close", false);
        vibrator = (Vibrator)getSystemService(Context.VIBRATOR_SERVICE);
        AndroidApplicationConfiguration config = new AndroidApplicationConfiguration();
        config.useImmersiveMode = true;
        config.useAccelerometer = false;
        config.useCompass = false;
        game = new NewtonsCradleGame(this);
        root = new FrameLayout(this);
        root.setBackgroundColor(INK);
        root.addView(initializeForView(game, config), new FrameLayout.LayoutParams(-1, -1));
        postRunnable(() -> { game.setSoundEnabled(audible); game.setCloseUp(closeUp); });
        buildControls();
        adSlot = new FrameLayout(this);
        adSlot.setVisibility(View.INVISIBLE);
        root.addView(adSlot, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            bottomInset = insets.getStableInsetBottom();
            topInset = android.os.Build.VERSION.SDK_INT >= 28 && insets.getDisplayCutout() != null
                    ? insets.getDisplayCutout().getSafeInsetTop() : 0;
            layoutControls();
            return insets;
        });
        root.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob) -> {
            if ((r-l) != (or-ol)) { layoutControls(); if (sdkReady) loadBanner(); }
        });
        setContentView(root);
        consent = UserMessagingPlatform.getConsentInformation(this);
        consent.requestConsentInfoUpdate(this, new ConsentRequestParameters.Builder().build(),
                () -> UserMessagingPlatform.loadAndShowConsentFormIfRequired(this, error -> syncConsent()),
                error -> { Log.i("CradleAds","Consent update " + error.getErrorCode()); syncConsent(); });
        syncConsent();
    }

    private void buildControls() {
        TextView title = new TextView(this);
        title.setText("Newton’s Cradle");
        title.setTextSize(25);
        title.setTypeface(Typeface.create("serif", Typeface.NORMAL));
        title.setTextColor(IVORY);
        title.setShadowLayer(dp(4), 0, dp(1), Color.BLACK);
        title.setGravity(Gravity.CENTER);
        root.addView(title, new FrameLayout.LayoutParams(-1, dp(56), Gravity.TOP));
        reveal = button("Controls", false, this::showPanel);
        root.addView(reveal, new FrameLayout.LayoutParams(dp(112), dp(48), Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL));
        reveal.setVisibility(View.GONE);
        panel = column();
        panel.setGravity(Gravity.CENTER);
        panel.setPadding(dp(5), dp(5), dp(5), dp(5));
        panel.setBackground(surface(0xf7312922, 0xf71c1916, BRASS));
        root.addView(panel, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL));
        LinearLayout actions = row(panel);
        add(actions, button("1 ball", true, () -> pull(1)));
        add(actions, button("2 balls", true, () -> pull(2)));
        pause = button("Pause", false, () -> {
            paused = !paused;
            boolean value = paused;
            postRunnable(() -> game.setPaused(value));
            refresh(); scheduleFade();
        });
        add(actions, pause);
        more = button("More", false, () -> { expanded = !expanded; refresh(); scheduleFade(); });
        add(actions, more);
        settings = column();
        panel.addView(settings);
        LinearLayout first = row(settings);
        add(first, button("Reset", false, () -> {
            paused = false; swinging = false;
            postRunnable(() -> { game.reset(); game.setPaused(false); });
            refresh(); scheduleFade();
        }));
        lens = button("", false, () -> {
            closeUp = !closeUp;
            boolean value = closeUp;
            preferences.edit().putBoolean("close", value).apply();
            postRunnable(() -> game.setCloseUp(value)); refresh();
        });
        add(first, lens);
        LinearLayout second = row(settings);
        sound = button("", false, () -> {
            audible = !audible;
            boolean value = audible;
            preferences.edit().putBoolean("sound", value).apply();
            postRunnable(() -> game.setSoundEnabled(value)); refresh();
        });
        vibration = button("", false, () -> {
            haptics = !haptics; preferences.edit().putBoolean("haptics", haptics).apply(); refresh();
        });
        add(second, sound); add(second, vibration);
        privacy = button("Privacy choices", false, () ->
                UserMessagingPlatform.showPrivacyOptionsForm(this, error -> {
                    if (error == null) discardBanner();
                    syncConsent();
                }));
        settings.addView(privacy, new LinearLayout.LayoutParams(-1, dp(48)));
        privacy.setVisibility(View.GONE);
        refresh();
    }

    private void refresh() {
        pause.setText(paused ? "Resume" : "Pause");
        more.setText(expanded ? "Less" : "More");
        settings.setVisibility(expanded ? View.VISIBLE : View.GONE);
        sound.setText(audible ? "Sound on" : "Sound off");
        vibration.setText(haptics ? "Vibration on" : "Vibration off");
        lens.setText(closeUp ? "View: close" : "View: wide");
    }

    private void pull(int count) {
        paused = false; swinging = true; expanded = false;
        postRunnable(() -> game.pull(count));
        refresh(); scheduleFade();
    }

    @Override public void sceneTouched(boolean grabbedBall) {
        runOnUiThread(() -> {
            if (grabbedBall) swinging = true;
            showPanel();
        });
    }

    private void showPanel() {
        panel.animate().cancel();
        panel.setAlpha(1f); panel.setVisibility(View.VISIBLE);
        reveal.setVisibility(View.GONE);
        scheduleFade();
    }

    private void scheduleFade() {
        handler.removeCallbacks(fade);
        AccessibilityManager accessibility = (AccessibilityManager)getSystemService(ACCESSIBILITY_SERVICE);
        if (swinging && !paused && !expanded && !accessibility.isEnabled())
            handler.postDelayed(fade, 4800);
    }

    private void hidePanel() {
        panel.animate().alpha(0f).setDuration(240).withEndAction(() -> {
            panel.setVisibility(View.GONE);
            reveal.setVisibility(View.VISIBLE);
        }).start();
    }

    private void layoutControls() {
        int width = root.getWidth();
        if (width <= 0) return;
        int inset = bottomInset;
        int widthDp = Math.round(width / getResources().getDisplayMetrics().density);
        // Reserve this distance for the controls even when no ad is present.
        // The game always uses the entire viewport, including the bottom edge.
        int bannerHeight = AdSize.getCurrentOrientationAnchoredAdaptiveBannerAdSize(this, widthDp).getHeightInPixels(this);
        int margin = inset + Math.max(dp(50), bannerHeight) + dp(16);
        FrameLayout.LayoutParams p = (FrameLayout.LayoutParams)panel.getLayoutParams();
        p.width = Math.min(width - dp(20), dp(424)); p.bottomMargin = margin; panel.setLayoutParams(p);
        p = (FrameLayout.LayoutParams)reveal.getLayoutParams(); p.bottomMargin = margin; reveal.setLayoutParams(p);
        View title = root.getChildAt(1);
        p = (FrameLayout.LayoutParams)title.getLayoutParams(); p.topMargin = topInset + dp(8); title.setLayoutParams(p);
        p = (FrameLayout.LayoutParams)adSlot.getLayoutParams(); p.bottomMargin = inset; adSlot.setLayoutParams(p);
    }

    private void syncConsent() {
        if (isFinishing() || isDestroyed()) return;
        privacy.setVisibility(consent.getPrivacyOptionsRequirementStatus() ==
                ConsentInformation.PrivacyOptionsRequirementStatus.REQUIRED ? View.VISIBLE : View.GONE);
        if (!consent.canRequestAds()) {
            discardBanner();
            return;
        }
        if (sdkReady) { if (banner == null) loadBanner(); return; }
        if (sdkStarting) return;
        sdkStarting = true;
        MobileAds.initialize(this, status -> runOnUiThread(() -> {
            sdkReady = true;
            loadBanner();
        }));
    }

    private void discardBanner() {
        handler.removeCallbacks(retry);
        adSlot.setVisibility(View.INVISIBLE);
        if (banner != null) {
            adSlot.removeView(banner);
            banner.destroy();
            banner = null;
        }
    }

    private void loadBanner() {
        if (!foreground || !sdkReady || !consent.canRequestAds() || isDestroyed() || root.getWidth() == 0) return;
        int width = Math.round(root.getWidth() / getResources().getDisplayMetrics().density);
        if (banner != null && width == adWidth) return;
        discardBanner();
        adWidth = width;
        AdView requested = new AdView(this);
        banner = requested;
        requested.setAdUnitId(BuildConfig.ADMOB_BANNER_ID);
        requested.setAdSize(AdSize.getCurrentOrientationAnchoredAdaptiveBannerAdSize(this, width));
        requested.setAdListener(new AdListener() {
            @Override public void onAdLoaded() {
                if (banner != requested) return;
                failures = 0;
                adSlot.setVisibility(View.VISIBLE);
                Log.i("CradleAds", "Banner loaded");
            }
            @Override public void onAdFailedToLoad(LoadAdError error) {
                if (banner != requested) return;
                Log.i("CradleAds", "Banner load failed " + error.getCode());
                // A visible banner's refresh is handled by the SDK. Retry a
                // failed first request only; never race two requests.
                if (adSlot.getVisibility() == View.VISIBLE) return;
                discardBanner();
                if (foreground && ++failures <= 3)
                    handler.postDelayed(retry, 30000L << (failures - 1));
            }
            @Override public void onAdImpression() { Log.i("CradleAds", "Banner impression"); }
        });
        adSlot.addView(requested, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER_HORIZONTAL));
        Log.i("CradleAds", "Banner requested");
        requested.loadAd(new AdRequest.Builder().build());
    }

    @Override public void impact(float strength) {
        if (!haptics || vibrator == null || !vibrator.hasVibrator()) return;
        long now = SystemClock.elapsedRealtime();
        if (now - lastImpact < 55) return;
        lastImpact = now;
        int ms = strength > .7f ? 24 : strength > .35f ? 16 : 10;
        vibrator.vibrate(VibrationEffect.createOneShot(ms, Math.min(210, 80 + Math.round(130 * strength))));
    }

    @Override protected void onPause() {
        foreground = false; handler.removeCallbacks(retry); handler.removeCallbacks(fade);
        if (banner != null) banner.pause();
        super.onPause();
    }
    @Override protected void onResume() {
        super.onResume(); foreground = true; failures = 0;
        if (banner != null) banner.resume(); else if (sdkReady) loadBanner();
        scheduleFade();
    }
    @Override protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        discardBanner(); super.onDestroy();
    }
    private LinearLayout column() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL); return layout;
    }
    private LinearLayout row(LinearLayout parent) {
        LinearLayout line = new LinearLayout(this);
        line.setOrientation(LinearLayout.HORIZONTAL); parent.addView(line); return line;
    }
    private void add(LinearLayout line, Button b) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -2, 1);
        p.setMargins(dp(2), dp(2), dp(2), dp(2)); line.addView(b, p);
    }
    private Button button(String text, boolean brass, Runnable action) {
        Button b = new Button(this);
        b.setAllCaps(false); b.setText(text); b.setTextSize(14);
        b.setMinWidth(0); b.setMinimumWidth(0); b.setMinHeight(dp(48)); b.setMinimumHeight(dp(48));
        b.setPadding(dp(2), 0, dp(2), 0);
        b.setTextColor(brass ? INK : IVORY);
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(0x44ffffff), surface(brass ? 0xffebc897 : 0xff433930, brass ? 0xffbb925b : 0xff302923,
                brass ? 0xfff8dbb0 : 0xff655342), null));
        b.setOnClickListener(v -> action.run());
        return b;
    }
    private GradientDrawable surface(int top, int bottom, int border) {
        GradientDrawable d = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{top,bottom});
        d.setCornerRadius(dp(10)); d.setStroke(dp(1), border); return d;
    }
    private int dp(int n) { return Math.round(n * getResources().getDisplayMetrics().density); }
}
