package io.github.sevincfurkan.noads.sdk

import io.github.sevincfurkan.noads.core.AdHook
import io.github.sevincfurkan.noads.core.AdType
import io.github.sevincfurkan.noads.core.CallOriginal
import io.github.sevincfurkan.noads.core.LoadedAds
import io.github.sevincfurkan.noads.core.Settings
import io.github.sevincfurkan.noads.core.before
import io.github.sevincfurkan.noads.core.callOrNull
import io.github.sevincfurkan.noads.core.deliver
import io.github.sevincfurkan.noads.core.findClassOrNull
import io.github.sevincfurkan.noads.core.hookDeclared
import io.github.sevincfurkan.noads.core.replace

/**
 * TopOn / Taku, a mediation SDK, rewarded video. Games that use it never call the ad networks behind it
 * (Mintegral, Pangle, Meta, ...): TopOn's adapters do. Skipping the ad here, where the game asked for it,
 * is what keeps those adapters from running and reporting an impression for an ad nobody saw.
 *
 * The SDK ships under two package names depending on its version and region, so both are tried. Only the
 * rewarded format is covered; interstitials follow the same pattern and can be added the same way.
 */
internal object TopOn : AdHook {
    override val name = "TopOn"

    private class Variant(val adClass: String, val adInfoGetter: String)

    private val variants = listOf(
        Variant("com.thinkup.rewardvideo.api.TURewardVideoAd", "getTUTopAdInfo"),
        Variant("com.anythink.rewardvideo.api.ATRewardVideoAd", "getATTopAdInfo"),
    )

    override fun install(classLoader: ClassLoader, settings: Settings): Boolean {
        var found = false
        for (variant in variants) {
            val adClass = classLoader.findClassOrNull(variant.adClass) ?: continue
            found = true
            // The load callbacks carry no argument, so the ad info comes from checkAdStatus() at show time.
            val ads = LoadedAds(loadCallbacks = emptySet())
            adClass.hookDeclared("setAdListener", before { it.args[0] = ads.register(it.thisObject, it.args[0]) })
            adClass.hookDeclared("show", replace { param ->
                if (!settings.isEnabled(AdType.REWARDED)) return@replace CallOriginal
                val ad = param.thisObject
                if (ad.callOrNull("isAdReady") != true) return@replace CallOriginal
                val listener = ads.listenerOf(ad) ?: return@replace CallOriginal
                val info = ad.callOrNull("checkAdStatus")?.callOrNull(variant.adInfoGetter)
                    ?: return@replace CallOriginal
                deliver("$name rewarded", TopOnFlows.rewarded(listener, info))
                null
            })
        }
        return found
    }
}
