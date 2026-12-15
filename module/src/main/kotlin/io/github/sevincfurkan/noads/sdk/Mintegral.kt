package io.github.sevincfurkan.noads.sdk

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
import io.github.sevincfurkan.noads.core.replace

/**
 * Mintegral / MBridge SDK (`com.mbridge.msdk`), an ad network that is also reached through mediation
 * adapters (MAX, AdMob, LevelPlay). Calls coming from those adapters are left alone, see [calledByMediation].
 */
internal object Mintegral : AdHook {
    override val name = "Mintegral"

    private const val OUT = "com.mbridge.msdk.out"
    const val REWARD_HANDLER = "$OUT.MBRewardVideoHandler"
    const val BID_REWARD_HANDLER = "$OUT.MBBidRewardVideoHandler"
    const val INTERSTITIAL_HANDLER = "$OUT.MBNewInterstitialHandler"
    const val BID_INTERSTITIAL_HANDLER = "$OUT.MBBidNewInterstitialHandler"
    const val BANNER_VIEW = "$OUT.MBBannerView"
    const val REWARD_LISTENER = "$OUT.RewardVideoListener"
    const val INTERSTITIAL_LISTENER = "$OUT.NewInterstitialListener"
    const val REWARD_INFO = "$OUT.RewardInfo"
    const val IDS = "$OUT.MBridgeIds"

    // Declared before `formats`: object properties initialise in order.
    private val REWARD_LOADED = setOf("onVideoLoadSuccess", "onLoadSuccess")
    private val INTERSTITIAL_LOADED = setOf("onLoadCampaignSuccess", "onResourceLoadSuccess")

    private class Format(
        val className: String,
        val label: String,
        val type: AdType,
        val listenerSetter: String,
        val loadCallbacks: Set<String>,
    )

    private val formats = listOf(
        Format(REWARD_HANDLER, "rewarded", AdType.REWARDED, "setRewardVideoListener", REWARD_LOADED),
        Format(BID_REWARD_HANDLER, "rewarded (bidding)", AdType.REWARDED, "setRewardVideoListener", REWARD_LOADED),
        Format(INTERSTITIAL_HANDLER, "interstitial", AdType.INTERSTITIAL, "setInterstitialVideoListener", INTERSTITIAL_LOADED),
        Format(BID_INTERSTITIAL_HANDLER, "interstitial (bidding)", AdType.INTERSTITIAL, "setInterstitialVideoListener", INTERSTITIAL_LOADED),
    )

    override fun install(classLoader: ClassLoader, settings: Settings): Boolean {
        var found = false
        for (format in formats) {
            val handler = classLoader.findClassOrNull(format.className) ?: continue
            found = true
            hookFullScreen(handler, format, settings, classLoader)
        }
        classLoader.findClassOrNull(BANNER_VIEW)?.let {
            found = true
            blockBanner(name, it, settings, "load", "loadFromBid")
        }
        return found
    }

    private fun hookFullScreen(handler: Class<*>, format: Format, settings: Settings, classLoader: ClassLoader) {
        val ads = LoadedAds(loadCallbacks = format.loadCallbacks)
        handler.hookDeclared(format.listenerSetter, before { it.args[0] = ads.register(it.thisObject, it.args[0]) })

        val what = "$name ${format.label}"
        handler.hookDeclared("show", replace { param ->
            if (!settings.isEnabled(format.type)) return@replace CallOriginal
            if (calledByMediation()) return@replace CallOriginal
            val ad = param.thisObject
            if (ad.callOrNull("isReady") != true) return@replace CallOriginal
            val listener = ads.listenerOf(ad) ?: return@replace CallOriginal
            val ids = ads.loadedOf(ad) ?: newInstance(classLoader, IDS) ?: return@replace CallOriginal
            val rewarded = format.type == AdType.REWARDED
            val info = newRewardInfo(classLoader, completed = rewarded) ?: return@replace CallOriginal
            val steps = if (rewarded) MintegralFlows.rewarded(listener, ids, info) else MintegralFlows.interstitial(listener, ids, info)
            deliver(what, steps)
            null
        })
    }

    /** `RewardInfo(boolean isCompleteView, String rewardName, String rewardAmount)`; games grant their own amount. */
    private fun newRewardInfo(classLoader: ClassLoader, completed: Boolean): Any? = try {
        classLoader.findClassOrNull(REWARD_INFO)
            ?.getConstructor(Boolean::class.javaPrimitiveType, String::class.java, String::class.java)
            ?.newInstance(completed, "", "0")
    } catch (_: Throwable) {
        null
    }

    private fun newInstance(classLoader: ClassLoader, className: String): Any? = try {
        classLoader.findClassOrNull(className)?.getConstructor()?.newInstance()
    } catch (_: Throwable) {
        null
    }
}
