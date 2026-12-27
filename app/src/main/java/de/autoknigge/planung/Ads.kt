package de.autoknigge.planung

import android.app.Activity
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.Modifier
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.Composable
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.Toast
import com.google.android.gms.ads.AdListener
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.AdSize
import com.google.android.gms.ads.AdView
import com.google.android.gms.ads.FullScreenContentCallback
import com.google.android.gms.ads.appopen.AppOpenAd
import com.google.android.gms.ads.LoadAdError
import com.google.android.gms.ads.MobileAds
import com.google.android.ump.ConsentInformation
import com.google.android.ump.ConsentRequestParameters
import com.google.android.ump.UserMessagingPlatform
import java.util.concurrent.atomic.AtomicBoolean

/** Werbung: erst Einwilligung (EU), dann Banner am unteren Rand. */
object Ads {
    private val initialized = AtomicBoolean(false)

    private fun testMode(activity: Activity): Boolean = activity.resources.getBoolean(R.bool.admob_test_mode)

    /** Führt [block] aus, sobald Werbung angefordert werden darf (nach der Einwilligung). */
    private fun whenAllowed(activity: Activity, block: () -> Unit) {
        val ci = UserMessagingPlatform.getConsentInformation(activity)
        val done = AtomicBoolean(false)
        fun go() {
            if ((ci.canRequestAds() || testMode(activity)) && done.compareAndSet(false, true)) block()
        }
        ci.requestConsentInfoUpdate(
            activity,
            ConsentRequestParameters.Builder().build(),
            { UserMessagingPlatform.loadAndShowConsentFormIfRequired(activity) { _ -> go() } },
            { _ -> go() }
        )
        // Einwilligung wurde bei einem früheren Start schon erteilt.
        go()
    }

    private fun init(activity: Activity) {
        if (initialized.compareAndSet(false, true)) MobileAds.initialize(activity) { }
    }

    fun attach(activity: Activity, container: LinearLayout) {
        whenAllowed(activity) { showBanner(activity, container); preloadInter(activity) }
    }

    private fun showBanner(activity: Activity, container: LinearLayout) {
        if (activity.isFinishing || activity.isDestroyed) return
        if (container.findViewWithTag<View>("ad") != null) return
        init(activity)
        val view = AdView(activity)
        view.tag = "ad"
        val dm = activity.resources.displayMetrics
        val widthDp = (dm.widthPixels / dm.density).toInt()
        view.setAdSize(AdSize.getCurrentOrientationAnchoredAdaptiveBannerAdSize(activity, widthDp))
        view.adUnitId = if (testMode(activity)) "ca-app-pub-3940256099942544/9214589741" else activity.getString(R.string.admob_banner_id)
        container.addView(
            view,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                .apply { gravity = Gravity.CENTER_HORIZONTAL }
        )
        view.adListener = object : AdListener() {
            override fun onAdFailedToLoad(error: LoadAdError) {}
        }
        view.loadAd(AdRequest.Builder().build())
    }

    /** Beim App-Start: lädt die Startanzeige (App Open) und zeigt sie im Vollbild, sobald sie bereit ist. */
    fun showStartAd(activity: Activity) {
        whenAllowed(activity) {
            init(activity)
            val unit = if (testMode(activity)) "ca-app-pub-3940256099942544/9257395921" else activity.getString(R.string.admob_appopen_id)
            AppOpenAd.load(
                activity,
                unit,
                AdRequest.Builder().build(),
                object : AppOpenAd.AppOpenAdLoadCallback() {
                    override fun onAdLoaded(ad: AppOpenAd) {
                        if (activity.isFinishing || activity.isDestroyed) return
                        ad.fullScreenContentCallback = object : FullScreenContentCallback() {
                            override fun onAdDismissedFullScreenContent() {
                                activity.window.decorView.postDelayed({
                                    activity.window.decorView.requestLayout()
                                    activity.window.decorView.invalidate()
                                }, 150)
                            }
                        }
                        ad.show(activity)
                    }

                    override fun onAdFailedToLoad(error: LoadAdError) {}
                }
            )
        }
    }

    private var inter: com.google.android.gms.ads.interstitial.InterstitialAd? = null
    private var interLoading = false
    private var lastInter = 0L

    /** Lädt die Zwischenanzeige im Voraus. */
    fun preloadInter(activity: Activity) {
        if (inter != null || interLoading) return
        whenAllowed(activity) {
            init(activity)
            interLoading = true
            com.google.android.gms.ads.interstitial.InterstitialAd.load(
                activity.applicationContext,
                if (testMode(activity)) "ca-app-pub-3940256099942544/1033173712" else activity.getString(R.string.admob_interstitial_id),
                AdRequest.Builder().build(),
                object : com.google.android.gms.ads.interstitial.InterstitialAdLoadCallback() {
                    override fun onAdLoaded(ad: com.google.android.gms.ads.interstitial.InterstitialAd) {
                        inter = ad
                        interLoading = false
                    }

                    override fun onAdFailedToLoad(error: LoadAdError) {
                        interLoading = false
                    }
                }
            )
        }
    }

    /**
     * Zeigt nach dem Speichern oder vor dem Exportieren die Zwischenanzeige (höchstens alle 3 Minuten) und führt danach [then] aus.
     * Ohne bereite Anzeige läuft [then] sofort.
     */
    fun showInter(activity: Activity, then: () -> Unit = {}) {
        val ad = inter
        val now = android.os.SystemClock.elapsedRealtime()
        if (ad == null || activity.isFinishing || activity.isDestroyed || now - lastInter < 180_000L) {
            preloadInter(activity)
            then()
            return
        }
        ad.fullScreenContentCallback = object : FullScreenContentCallback() {
            override fun onAdDismissedFullScreenContent() {
                inter = null
                preloadInter(activity)
                then()
            }

            override fun onAdFailedToShowFullScreenContent(e: com.google.android.gms.ads.AdError) {
                inter = null
                preloadInter(activity)
                then()
            }
        }
        lastInter = now
        inter = null
        ad.show(activity)
    }

    /** Öffnet die Werbe-Einstellungen: Einwilligungsformular, falls nötig, sonst eine Erklärung mit Link zu Google. */
    fun showPrivacyOptions(activity: Activity) {
        val ci = UserMessagingPlatform.getConsentInformation(activity)
        if (ci.privacyOptionsRequirementStatus == ConsentInformation.PrivacyOptionsRequirementStatus.REQUIRED) {
            UserMessagingPlatform.showPrivacyOptionsForm(activity) { _ -> }
            return
        }
        android.app.AlertDialog.Builder(activity)
            .setTitle("Werbe-Einstellungen")
            .setMessage(
                "Hier kannst du deine Auswahl zur Werbung ändern. Mit „Auswahl zurücksetzen“ fragt die App dich sofort noch einmal, " +
                    "ob du der Nutzung deiner Daten für Werbezwecke zustimmst.\n\n" +
                    "Wie Google Werbung für dich personalisiert, kannst du außerdem in den Anzeigen-Einstellungen von Google ändern."
            )
            .setPositiveButton("Auswahl zurücksetzen") { _, _ ->
                try {
                    ci.reset()
                    ci.requestConsentInfoUpdate(
                        activity,
                        ConsentRequestParameters.Builder().build(),
                        { UserMessagingPlatform.loadAndShowConsentFormIfRequired(activity) { _ -> } },
                        { _ -> }
                    )
                } catch (e: Exception) {
                    Toast.makeText(activity, "Das Zurücksetzen hat nicht geklappt.", Toast.LENGTH_LONG).show()
                }
            }
            .setNeutralButton("Google-Einstellungen") { _, _ ->
                try {
                    activity.startActivity(
                        android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("https://adssettings.google.com"))
                    )
                } catch (e: Exception) {
                    Toast.makeText(activity, "Kein Browser gefunden.", Toast.LENGTH_LONG).show()
                }
            }
            .setNegativeButton("Schließen", null)
            .show()
    }

    /** Native Anzeige für die Planliste: liefert die geladene Anzeige an [onLoaded]; ohne Einwilligung oder Anzeige passiert nichts. */
    fun loadNative(activity: Activity, onLoaded: (com.google.android.gms.ads.nativead.NativeAd) -> Unit) {
        whenAllowed(activity) {
            if (activity.isFinishing || activity.isDestroyed) return@whenAllowed
            init(activity)
            com.google.android.gms.ads.AdLoader.Builder(
                activity,
                if (testMode(activity)) "ca-app-pub-3940256099942544/2247696110" else activity.getString(R.string.admob_native_id)
            )
                .forNativeAd { n -> if (activity.isDestroyed) n.destroy() else onLoaded(n) }
                .build().loadAd(AdRequest.Builder().build())
        }
    }
}

/** Native Anzeige als Karte (Dashboard). Bleibt unsichtbar ohne Einwilligung oder ohne Anzeige. */
@Composable
fun NativeAdCard() {
    val activity = LocalContext.current as? Activity ?: return
    var ad by remember { mutableStateOf<com.google.android.gms.ads.nativead.NativeAd?>(null) }
    androidx.compose.runtime.DisposableEffect(Unit) {
        Ads.loadNative(activity) { n -> ad?.destroy(); ad = n }
        onDispose { ad?.destroy(); ad = null }
    }
    val n = ad ?: return
    AndroidView(
        modifier = Modifier.fillMaxWidth(),
        factory = { ctx ->
            val d = ctx.resources.displayMetrics.density
            fun dp(v: Int) = (v * d).toInt()
            val view = com.google.android.gms.ads.nativead.NativeAdView(ctx)
            val col = android.widget.LinearLayout(ctx).apply {
                orientation = android.widget.LinearLayout.VERTICAL
                setPadding(dp(12), dp(10), dp(12), dp(12))
                background = android.graphics.drawable.GradientDrawable().apply {
                    setColor(0xFF123A2E.toInt()); cornerRadius = dp(14).toFloat(); setStroke(dp(1), 0xFFE3B341.toInt())
                }
            }
            col.addView(android.widget.TextView(ctx).apply {
                text = "Anzeige"; textSize = 11f; setTextColor(0xFF1A1200.toInt()); setBackgroundColor(0xFFE3B341.toInt())
                setPadding(dp(6), dp(1), dp(6), dp(1))
            }, android.widget.LinearLayout.LayoutParams(-2, -2))
            val head = android.widget.TextView(ctx).apply {
                text = n.headline; textSize = 16f; setTextColor(0xFFE3B341.toInt()); typeface = android.graphics.Typeface.DEFAULT_BOLD
            }
            col.addView(head, android.widget.LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
            view.headlineView = head
            val media = com.google.android.gms.ads.nativead.MediaView(ctx)
            col.addView(media, android.widget.LinearLayout.LayoutParams(-1, dp(150)).apply { topMargin = dp(6) })
            view.mediaView = media
            n.body?.let {
                val body = android.widget.TextView(ctx).apply { text = it; textSize = 13f; setTextColor(0xFFEAF2EE.toInt()) }
                col.addView(body, android.widget.LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
                view.bodyView = body
            }
            n.callToAction?.let {
                val cta = android.widget.Button(ctx).apply { text = it; isAllCaps = false; isClickable = false }
                col.addView(cta, android.widget.LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
                view.callToActionView = cta
            }
            view.addView(col)
            view.setNativeAd(n)
            view
        }
    )
}
