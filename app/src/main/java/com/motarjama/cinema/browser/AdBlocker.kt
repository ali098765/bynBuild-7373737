package com.motarjama.cinema.browser

import android.net.Uri
import android.webkit.WebResourceResponse
import java.io.ByteArrayInputStream

object AdBlocker {

    private val blockedHostKeywords = listOf(
        "doubleclick.net",
        "googlesyndication.com",
        "googleadservices.com",
        "googletagmanager.com",
        "googletagservices.com",
        "adservice.google.",
        "pagead2.",
        "popads.net",
        "popcash.net",
        "propellerads.com",
        "adsterra.com",
        "exoclick.com",
        "juicyads.com",
        "trafficjunky.",
        "tsyndicate.com",
        "realsrv.com",
        "magsrv.com",
        "outbrain.com",
        "taboola.com",
        "mgid.com",
        "revcontent.com",
        "adnxs.com",
        "criteo.com",
        "scorecardresearch.com",
        "hotjar.com",
        "quantserve.com",
        "zedo.com",
        "clickadu.com",
        "monetag.com",
        "hilltopads.net",
        "highperformanceformat.com",
        "profitabledisplaynetwork.com",
        "yandex.ru/ads",
        "mc.yandex.ru",
        "adroll.com",
        "pubmatic.com",
        "rubiconproject.com",
        "openx.net",
        "casalemedia.com",
        "smartadserver.com",
        "serving-sys.com",
        "adsafeprotected.com",
        "moatads.com",
        "bannersnack.com",
        "shorte.st",
        "bc.vc",
        "adf.ly",
        "ouo.io",
        "linkvertise.com"
    )

    private val blockedPathKeywords = listOf(
        "/ads/",
        "/adserver",
        "/adview",
        "/popunder",
        "/popup.",
        "/banner/",
        "/preroll",
        "/midroll",
        "/vast.",
        "/vpaid.",
        "/doubleclick",
        "pagead/",
        "adsbygoogle"
    )

    fun shouldBlock(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        val lower = url.lowercase()
        // Never block actual video streams or subtitles
        if (lower.contains(".m3u8") || lower.contains(".mp4") ||
            lower.contains(".vtt") || lower.contains(".srt") ||
            lower.contains("/api/timedtext")
        ) {
            return false
        }
        val host = runCatching { Uri.parse(url).host.orEmpty().lowercase() }.getOrDefault("")
        if (host.isNotEmpty() && blockedHostKeywords.any { host.contains(it) }) {
            return true
        }
        return blockedPathKeywords.any { lower.contains(it) }
    }

    fun emptyResponse(): WebResourceResponse =
        WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))

    const val INJECT_CLEANUP_JS = """
        (function() {
            try {
                window.open = function() { return null; };
                if (document.getElementById('motarjama-adblock-style')) return;
                var style = document.createElement('style');
                style.id = 'motarjama-adblock-style';
                style.innerHTML = [
                    'ins.adsbygoogle, .adsbygoogle, [id^="google_ads_"], [class*="ad-banner"],',
                    '[class*="ad-container"], [class*="adsbox"], [class*="popunder"],',
                    '[class*="overlay-ad"], [id*="overlay-ad"], iframe[src*="doubleclick"],',
                    'iframe[src*="googlesyndication"], iframe[src*="exoclick"],',
                    'iframe[src*="juicyads"], iframe[src*="adsterra"], iframe[src*="popads"]',
                    '{ display: none !important; visibility: hidden !important; pointer-events: none !important; }'
                ].join(' ');
                (document.head || document.documentElement).appendChild(style);
            } catch (e) {}
        })();
    """
}
