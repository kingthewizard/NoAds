package io.github.sevincfurkan.noads.sdk

import io.github.sevincfurkan.noads.core.AdHook
import io.github.sevincfurkan.noads.core.AdType
import io.github.sevincfurkan.noads.core.CallOriginal
import io.github.sevincfurkan.noads.core.LoadedAds
import io.github.sevincfurkan.noads.core.Settings
import io.github.sevincfurkan.noads.core.after
import io.github.sevincfurkan.noads.core.before
import io.github.sevincfurkan.noads.core.blockBanner
import io.github.sevincfurkan.noads.core.callOrNull
import io.github.sevincfurkan.noads.core.calledByMediation
import io.github.sevincfurkan.noads.core.deliver
import io.github.sevincfurkan.noads.core.findClassOrNull
import io.github.sevincfurkan.noads.core.hookDeclared
import io.github.sevincfurkan.noads.core.hookNearest
import io.github.sevincfurkan.noads.core.replace
import java.lang.reflect.Method
import java.util.Collections
import java.util.WeakHashMap

/**
 * Meta Audience Network (`com.facebook.ads`): rewarded video, interstitial and banner. It is also reached
 * through mediation adapters (AdMob, MAX, TopOn, ...); calls from those are left alone, see [calledByMediation].
 *
 * Unlike most SDKs the listener is not set on the ad: the current API passes it to a load-config builder,
 * `ad.loadAd(ad.buildLoadAdConfig().withAdListener(listener).build())`. The builder's class is private to the
 * SDK, so it is found at runtime from what `buildLoadAdConfig()` returns. The deprecated
 * `ad.setAdListener(listener)` is covered too.
 */
internal object MetaAds : AdHook {
    override val name = "Meta Audience Network"

    private const val ADS = "com.facebook.ads"
    const val REWARDED_AD = "$ADS.RewardedVideoAd"
    const val INTERSTITIAL_AD = "$ADS.InterstitialAd"
    const val AD_VIEW = "$ADS.AdView"

    private class Format(val className: String, val label: String, val type: AdType)

    private val formats = listOf(
        Format(REWARDED_AD, "rewarded", AdType.REWARDED),
        Format(INTERSTITIAL_AD, "interstitial", AdType.INTERSTITIAL),
    )

    override fun install(classLoader: ClassLoader, settings: Settings): Boolean {
        var found = false
        for (format in formats) {
            val adClass = classLoader.findClassOrNull(format.className) ?: continue
            found = true
            hookFullScreen(adClass, format, settings)
        }
        classLoader.findClassOrNull(AD_VIEW)?.let {
            found = true
            blockBanner(name, it, settings, "loadAd")
        }
        return found
    }

    private fun hookFullScreen(adClass: Class<*>, format: Format, settings: Settings) {
        val ads = LoadedAds(loadCallbacks = emptySet())
        val adOfBuilder: MutableMap<Any, Any> = Collections.synchronizedMap(WeakHashMap())
        val hookedBuilders: MutableSet<Class<*>> = Collections.synchronizedSet(HashSet())

        adClass.hookDeclared("buildLoadAdConfig", after { param ->
            val builder = param.result ?: return@after
            adOfBuilder[builder] = param.thisObject
            if (hookedBuilders.add(builder.javaClass)) {
                builder.javaClass.hookNearest("withAdListener", null, before { p ->
                    val ad = adOfBuilder[p.thisObject] ?: return@before
                    p.args[0] = ads.register(ad, p.args[0])
                })
            }
        })
        adClass.hookDeclared("setAdListener", before { it.args[0] = ads.register(it.thisObject, it.args[0]) })

        val what = "$name ${format.label}"
        adClass.hookDeclared("show", replace { param ->
            if (!settings.isEnabled(format.type)) return@replace CallOriginal
            if (calledByMediation()) return@replace CallOriginal
            val ad = param.thisObject
            if (ad.callOrNull("isAdLoaded") != true || ad.callOrNull("isAdInvalidated") == true) return@replace CallOriginal
            val listener = ads.listenerOf(ad) ?: return@replace CallOriginal
            val steps = if (format.type == AdType.REWARDED) MetaFlows.rewarded(listener) else MetaFlows.interstitial(listener, ad)
            deliver(what, steps)
            // show() reports whether the ad went up, and games read that, so answer true.
            if ((param.method as? Method)?.returnType == Boolean::class.javaPrimitiveType) true else null
        })
    }
}
