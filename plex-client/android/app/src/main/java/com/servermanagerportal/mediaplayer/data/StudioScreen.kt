package com.servermanagerportal.mediaplayer.data

import org.json.JSONObject

/** A native Studio / Network page: the studio's titles as a poster grid under the same two-line heading as a collection. */
class StudioScreen(
    private val studio: (key: String, query: Map<String, String>, alt: List<String>) -> JSONObject,
    private val settings: () -> JSONObject,
) {
    fun load(studioKey: String, name: String, sectionKey: String, mediaType: String, alts: List<String>, eyebrow: String, menuOpen: Boolean = false): JSONObject {
        val query = HashMap<String, String>()
        if (name.isNotEmpty()) query["name"] = name
        if (sectionKey.isNotEmpty()) query["section"] = sectionKey
        if (mediaType.isNotEmpty()) query["type"] = mediaType
        val data = studio(studioKey, query, alts)
        val title = Js.str(data.optJSONObject("studio")?.opt("name")).ifEmpty { name.ifEmpty { eyebrow } }
        return CollectionScreen({ _, _ -> JSONObject() }, settings).fromItems(Js.list(data.opt("items")), title, eyebrow, menuOpen)
    }
}
