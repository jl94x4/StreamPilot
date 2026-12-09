package com.servermanagerportal.mediaplayer.data

import org.json.JSONObject

/**
 * The geometry profile the phone title page needs (`NativeProfile` in nativeBuild.ts), computed from the screen instead of
 * measured from a scrape of the web page. The numbers are the phone stylesheet's own rules (input.css, `html[data-phone="1"]`):
 * Cast photos 7.1rem, season posters 7.6rem, extras stills 15.5rem, related posters min(29vw, 10rem), the clear logo 4.75rem high
 * and at most min(92% of the page width, 20rem), episode rows 7.8rem stills. Every size snaps down to the layout grid
 * (1/64 css px per device pixel), like the browser's own layout does.
 * Checked against profiles recorded from the web page at 360, 412 and 448 css px wide (see PhoneTitleGeometryTest).
 */
object PhoneTitleGeometry {
    /** @param vw page width in css px, @param rem the root font size in css px (16 by default), @param dpr device pixel ratio.
     *  @param logoAspect natural width / height of the title's clear logo, or null when it has none (or it is not known yet).
     *  @param tick corner of the watched tick on posters ("top-left", "top-right", "bottom-left", "bottom-right"). */
    fun profile(vw: Double, rem: Double, dpr: Double, logoAspect: Double?, tick: String = "bottom-left"): JSONObject {
        val unit = dpr * 64.0
        fun snap(v: Double) = Math.floor(v * unit + 1e-6) / unit
        val gap = snap(0.55 * rem)
        val pad = 1.0 * rem
        fun item(w: Double, h: Double, tickFrame: Boolean): JSONObject {
            val o = JSONObject().put("w", w).put("h", h).put("cw", w).put("fx", 0).put("fy", 0).put("phSize", 0)
            if (tickFrame) {
                val s = 1.5 * rem
                val edge = 0.375 * rem
                val x = if (tick.endsWith("left")) edge else w - edge - s
                val y = if (tick.startsWith("top")) edge else h - edge - s
                o.put("tick", JSONObject().put("x", x).put("y", y).put("s", s))
            }
            return o
        }
        fun rail(item: JSONObject, gap: Double) = JSONObject().put("item", item).put("gap", gap).put("left", pad)
        val cast = snap(7.1 * rem)
        val season = snap(7.6 * rem)
        val extra = snap(15.5 * rem)
        val related = snap(Math.min(0.29 * vw, 10 * rem))
        val rails = JSONObject()
            .put("cast", rail(item(cast, cast, false), gap))
            .put("extras", rail(item(extra, snap((extra - 2) * 9 / 16 + 2), false), gap))
            .put("related", rail(item(related, snap(related * 1.5), true), gap))
            .put("seasons", rail(item(season, snap(season * 1.5 - 1), true), snap(1.0 * rem)))
        val aw = snap(7.8 * rem)
        val ay = snap(0.7 * rem)
        val tx = snap(7.8 * rem + 0.85 * rem)
        val badgeW = snap(1.75 * rem)
        val eps = JSONObject()
            .put("row", JSONObject().put("ax", 0).put("ay", ay).put("aw", aw).put("ah", snap(aw * 9 / 16)).put("tx", tx).put("tw", snap(vw - 2 * pad - tx)))
            .put("badge", JSONObject().put("w", badgeW).put("h", 19.432292938232422 / 16 * rem).put("x", snap(aw - badgeW)).put("y", ay).put("br", "0px 0px 0px ${0.45 * rem}px"))
            .put("tick", JSONObject().put("x", 0.3 * rem).put("y", 3.85 * rem).put("s", 1.0 * rem))
        val out = JSONObject().put("key", "${vw.toInt()}x${rem.toInt()}px|").put("rails", rails).put("kvLw", 7.25 * rem).put("eps", eps)
        if (logoAspect != null && logoAspect > 0) {
            val h = snap(4.75 * rem)
            out.put("logo", JSONObject().put("w", snap(Math.min(Math.min(h * logoAspect, 0.92 * (vw - 2 * pad)), 20 * rem))).put("h", h).put("br", 0))
        }
        return out
    }
}
