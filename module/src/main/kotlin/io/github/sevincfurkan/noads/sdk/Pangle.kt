package io.github.sevincfurkan.noads.sdk

import io.github.sevincfurkan.noads.core.AdHook
import io.github.sevincfurkan.noads.core.AdType
import io.github.sevincfurkan.noads.core.CallOriginal
import io.github.sevincfurkan.noads.core.LoadedAds
import io.github.sevincfurkan.noads.core.Settings
import io.github.sevincfurkan.noads.core.before
import io.github.sevincfurkan.noads.core.calledByMediation
import io.github.sevincfurkan.noads.core.deliver
import io.github.sevincfurkan.noads.core.findClassOrNull
import io.github.sevincfurkan.noads.core.hookDeclared
import io.github.sevincfurkan.noads.core.hookNearest
import io.github.sevincfurkan.noads.core.implement
import io.github.sevincfurkan.noads.core.replace
import io.github.sevincfurkan.noads.core.spyOn
import java.util.Collections

/**
 * Pangle (`com.bytedance.sdk.openadsdk.api`, the "PAG" API): rewarded and interstitial. The legacy `TT*` API
 * is not covered. `PAGRewardedAd` and `PAGInterstitialAd` are abstract, so the concrete class that carries
 * `show()` is only known once an ad has loaded: it is hooked from the load callback, before the app hears of it.
 */
internal object Pangle : AdHook {
    override val name = "Pangle"

    private const val API = "com.bytedance.sdk.openadsdk.api"
    const val REWARDED_AD = "$API.reward.PAGRewardedAd"
    const val REWARDED_LISTENER = "$API.reward.PAGRewardedAdInteractionListener"
    const val REWARD_ITEM = "$API.reward.PAGRewardItem"
    const val INTERSTITIAL_AD = "$API.interstitial.PAGInterstitialAd"
    const val INTERSTITIAL_LISTENER = "$API.interstitial.PAGInterstitialAdInteractionListener"

    private class Format(val adClass: String, val label: String, val type: AdType)

    private val formats = listOf(
        Format(REWARDED_AD, "rewarded", AdType.REWARDED),
        Format(INTERSTITIAL_AD, "interstitial", AdType.INTERSTITIAL),
    )

    override fun install(classLoader: ClassLoader, settings: Settings): Boolean {
        var found = false
        for (format in formats) {
            val base = classLoader.findClassOrNull(format.adClass) ?: continue
            found = true
            val ads = LoadedAds(loadCallbacks = emptySet())
            val hooked: MutableSet<Class<*>> = Collections.synchronizedSet(HashSet())
            val onLoaded = { ad: Any -> hookConcrete(ad.javaClass, base, format, ads, hooked, settings, classLoader) }
            // Static `loadAd(slotId, request, loadListener)`; the listener is the argument that implements a *LoadListener.
            for (loadMethod in listOf("loadAd", "load")) {
                base.hookDeclared(loadMethod, before { param ->
                    val index = param.args.indexOfFirst { arg ->
                        arg != null && arg.javaClass.interfaces.any { it.name.endsWith("LoadListener") }
                    }
                    if (index >= 0) {
                        param.args[index] = spyOn(param.args[index]!!) { method, args ->
                            if (method == "onAdLoaded") args.firstOrNull()?.let(onLoaded)
                        }
                    }
                })
            }
        }
        return found
    }

    private fun hookConcrete(
        concrete: Class<*>,
        base: Class<*>,
        format: Format,
        ads: LoadedAds,
        hooked: MutableSet<Class<*>>,
        settings: Settings,
        classLoader: ClassLoader,
    ) {
        if (!hooked.add(concrete)) return
        concrete.hookNearest("setAdInteractionListener", base, before { it.args[0] = ads.register(it.thisObject, it.args[0]) })
        val what = "$name ${format.label}"
        concrete.hookNearest("show", base, replace { param ->
            if (!settings.isEnabled(format.type)) return@replace CallOriginal
            if (calledByMediation("com.taurusx.")) return@replace CallOriginal
            val listener = ads.listenerOf(param.thisObject) ?: return@replace CallOriginal
            val steps = if (format.type == AdType.REWARDED) {
                val item = newRewardItem(classLoader) ?: return@replace CallOriginal
                PangleFlows.rewarded(listener, item)
            } else {
                PangleFlows.interstitial(listener)
            }
            deliver(what, steps)
            null
        })
    }

    /** PAGRewardItem carries the reward name and amount configured on Pangle; the game grants its own. */
    private fun newRewardItem(classLoader: ClassLoader): Any? = try {
        val type = classLoader.findClassOrNull(REWARD_ITEM)
        when {
            type == null -> null
            type.isInterface -> implement(type, "getRewardAmount" to 0, "getRewardName" to "")
            else -> type.getConstructor(Int::class.javaPrimitiveType, String::class.java).newInstance(0, "")
        }
    } catch (_: Throwable) {
        null
    }
}
