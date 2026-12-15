package io.github.sevincfurkan.noads.sdk

import android.view.View
import io.github.sevincfurkan.noads.core.AdHook
import io.github.sevincfurkan.noads.core.AdType
import io.github.sevincfurkan.noads.core.CallOriginal
import io.github.sevincfurkan.noads.core.LoadedAds
import io.github.sevincfurkan.noads.core.Settings
import io.github.sevincfurkan.noads.core.before
import io.github.sevincfurkan.noads.core.blockBanner
import io.github.sevincfurkan.noads.core.callOrNull
import io.github.sevincfurkan.noads.core.calledByMediation
import io.github.sevincfurkan.noads.core.deliver
import io.github.sevincfurkan.noads.core.findClassOrNull
import io.github.sevincfurkan.noads.core.hookDeclared
import io.github.sevincfurkan.noads.core.implement
import io.github.sevincfurkan.noads.core.replace

/**
 * TaurusX SDK (`com.taurusx.tax:ads`). Its public ad classes are `TaurusXRewardedAds`, `TaurusXInterstitialAds`
 * and `TaurusXBannerAds`, per the vendor's Android guide. The guide does not name their Java package, so
 * [PACKAGES] lists the candidates; the first one that exists in the app is used.
 */
internal object TaurusX : AdHook {
    override val name = "TaurusX"

    val PACKAGES = listOf("com.taurusx.tax.api.", "com.taurusx.tax.")
    const val REWARDED = "TaurusXRewardedAds"
    const val INTERSTITIAL = "TaurusXInterstitialAds"
    const val BANNER = "TaurusXBannerAds"

    private fun ClassLoader.taurus(simpleName: String): Class<*>? =
        PACKAGES.firstNotNullOfOrNull { findClassOrNull(it + simpleName) }

    override fun install(classLoader: ClassLoader, settings: Settings): Boolean {
        var found = false
        classLoader.taurus(REWARDED)?.let {
            found = true
            hookFullScreen(it, "rewarded", AdType.REWARDED, "showReward", settings)
        }
        classLoader.taurus(INTERSTITIAL)?.let {
            found = true
            hookFullScreen(it, "interstitial", AdType.INTERSTITIAL, "show", settings)
        }
        classLoader.taurus(BANNER)?.let {
            found = true
            blockBanner(name, it, settings, "loadBanner") { param -> param.thisObject.callOrNull("getAdView") as? View }
        }
        return found
    }

    private fun hookFullScreen(ad: Class<*>, label: String, type: AdType, showMethod: String, settings: Settings) {
        val ads = LoadedAds(loadCallbacks = emptySet())
        ad.hookDeclared("setListener", before { it.args[0] = ads.register(it.thisObject, it.args[0]) })

        val what = "$name $label"
        ad.hookDeclared(showMethod, replace { param ->
            if (!settings.isEnabled(type)) return@replace CallOriginal
            if (calledByMediation()) return@replace CallOriginal
            val instance = param.thisObject
            if (instance.callOrNull("isReady") != true) return@replace CallOriginal
            val listener = ads.listenerOf(instance) ?: return@replace CallOriginal
            val steps = if (type == AdType.REWARDED) {
                val item = newRewardItem(ad) ?: return@replace CallOriginal
                TaurusXFlows.rewarded(listener, item)
            } else {
                TaurusXFlows.interstitial(listener)
            }
            deliver(what, steps)
            null
        })
    }

    /**
     * `TaurusXRewardedAds.RewardItem` is a nested type whose constructor the guide does not show: build it as an
     * interface proxy, or with default values through whichever constructor accepts them.
     */
    private fun newRewardItem(rewardedAds: Class<*>): Any? = try {
        val type = rewardedAds.declaredClasses.firstOrNull { it.simpleName == "RewardItem" }
        when {
            type == null -> null
            type.isInterface -> implement(type, "getAmount" to 0, "getName" to "", "getType" to "")
            else -> type.declaredConstructors.firstNotNullOfOrNull { ctor ->
                try {
                    ctor.isAccessible = true
                    ctor.newInstance(*ctor.parameterTypes.map(::defaultFor).toTypedArray())
                } catch (_: Throwable) {
                    null
                }
            }
        }
    } catch (_: Throwable) {
        null
    }

    private fun defaultFor(type: Class<*>): Any? = when (type) {
        java.lang.Boolean.TYPE -> false
        java.lang.Integer.TYPE -> 0
        java.lang.Long.TYPE -> 0L
        java.lang.Float.TYPE -> 0f
        java.lang.Double.TYPE -> 0.0
        String::class.java -> ""
        else -> null
    }
}
