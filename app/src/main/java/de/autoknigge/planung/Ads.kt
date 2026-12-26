package de.autoknigge.planung

import android.app.Activity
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
}
