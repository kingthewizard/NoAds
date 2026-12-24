package io.github.sevincfurkan.noads.sdk

import io.github.sevincfurkan.noads.core.AdHook
import io.github.sevincfurkan.noads.core.AdType
import io.github.sevincfurkan.noads.core.CallOriginal
import io.github.sevincfurkan.noads.core.LoadedAds
import io.github.sevincfurkan.noads.core.Settings
import io.github.sevincfurkan.noads.core.before
import io.github.sevincfurkan.noads.core.blockBanner
import io.github.sevincfurkan.noads.core.callOrNull
import io.github.sevincfurkan.noads.core.deliver
import io.github.sevincfurkan.noads.core.findClassOrNull
import io.github.sevincfurkan.noads.core.hookDeclared
import io.github.sevincfurkan.noads.core.replace
import io.github.sevincfurkan.noads.core.staticFieldOrNull

/**
 * Aggregatortech OVSDK (`com.aggregatortech.sdk:agt-ovsdk`, API in `com.aggregatortech.ovsdk.api.format`): an
 * ad aggregator in the TopOn family. Games call it directly, and its adapters call the ad networks behind it
 * (Mintegral, Pangle, Meta, ...), so the ad is skipped here and the network hooks leave adapter calls alone
 * (the package is in `MEDIATION_PACKAGES`).
 *
 * The listener is set on the ad with `setListener`, readiness is `isAdReady()`, and none of the load callbacks
 * carries an argument, so nothing needs remembering beyond the listener.
 */
internal object AgtOvSdk : AdHook {
    override val name = "AGT OVSDK"

    private const val FORMAT = "com.aggregatortech.ovsdk.api.format"
    const val REWARDED_AD = "$FORMAT.AGTRewardedVideoAd"
    const val INTERSTITIAL_AD = "$FORMAT.AGTInterstitialAd"
    const val SPLASH_AD = "$FORMAT.AGTSplashAd"
    const val BANNER_VIEW = "$FORMAT.AGTBannerView"
    const val SPLASH_EXTRA_INFO = "$FORMAT.AGTSplashAdExtraInfo"
    const val SPLASH_DISMISS_TYPE = "$FORMAT.AGTSplashAdExtraInfo\$SPLASH_DISMISS_TYPE"

    private class Format(val className: String, val label: String, val type: AdType)

    private val formats = listOf(
        Format(REWARDED_AD, "rewarded", AdType.REWARDED),
        Format(INTERSTITIAL_AD, "interstitial", AdType.INTERSTITIAL),
        Format(SPLASH_AD, "splash", AdType.APP_OPEN),
    )

    override fun install(classLoader: ClassLoader, settings: Settings): Boolean {
        var found = false
        for (format in formats) {
            val adClass = classLoader.findClassOrNull(format.className) ?: continue
            found = true
            hookFullScreen(adClass, format, settings, classLoader)
        }
        classLoader.findClassOrNull(BANNER_VIEW)?.let {
            found = true
            blockBanner(name, it, settings, "load")
        }
        return found
    }

    private fun hookFullScreen(adClass: Class<*>, format: Format, settings: Settings, classLoader: ClassLoader) {
        val ads = LoadedAds(loadCallbacks = emptySet())
        adClass.hookDeclared("setListener", before { it.args[0] = ads.register(it.thisObject, it.args[0]) })

        val what = "$name ${format.label}"
        // show(Activity) for rewarded and interstitial, show(ViewGroup) for splash.
        adClass.hookDeclared("show", replace { param ->
            if (!settings.isEnabled(format.type)) return@replace CallOriginal
            val ad = param.thisObject
            if (ad.callOrNull("isAdReady") != true) return@replace CallOriginal
            val listener = ads.listenerOf(ad) ?: return@replace CallOriginal
            val steps = when (format.type) {
                AdType.REWARDED -> AgtFlows.rewarded(listener)
                AdType.INTERSTITIAL -> AgtFlows.interstitial(listener)
                else -> AgtFlows.splash(listener, newSplashExtraInfo(classLoader) ?: return@replace CallOriginal)
            }
            deliver(what, steps)
            null
        })
    }

    /** `AGTSplashAdExtraInfo(int dismissType)` with `SPLASH_DISMISS_TYPE.NORMAL`: the splash ended on its own. */
    private fun newSplashExtraInfo(classLoader: ClassLoader): Any? = try {
        val normal = classLoader.findClassOrNull(SPLASH_DISMISS_TYPE)?.staticFieldOrNull("NORMAL") as? Int
        if (normal == null) null
        else classLoader.findClassOrNull(SPLASH_EXTRA_INFO)?.getConstructor(Int::class.javaPrimitiveType)?.newInstance(normal)
    } catch (_: Throwable) {
        null
    }
}
