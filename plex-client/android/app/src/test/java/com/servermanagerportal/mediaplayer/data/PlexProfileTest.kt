package com.servermanagerportal.mediaplayer.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlexProfileTest {
    @Test fun accountPicturesAreAskedForLarge() {
        assertEquals("https://plex.tv/users/abc/avatar?c=1&s=512", PlexProfile.sharpAvatar("https://plex.tv/users/abc/avatar?c=1"))
        assertEquals("https://api.plex.tv/users/abc/avatar?s=512", PlexProfile.sharpAvatar("https://api.plex.tv/users/abc/avatar"))
        assertEquals("https://example.com/a.jpg", PlexProfile.sharpAvatar("https://example.com/a.jpg"))
    }

    private val reply = JSONObject(
        """{"data":{"userV2":{"followersCount":81,"followingCount":80,"watchStats":{"movieAmount":"126","movieSuffix":"","showAmount":"467","showSuffix":"","episodeAmount":"4.1","episodeSuffix":"K"}},
        "user":{"username":"u","displayName":"Name","avatar":"https://a","createdAt":"2023-07-10T00:00:00Z",
        "watchHistory":{"nodes":[{"metadataItem":{"id":"e1","type":"EPISODE","title":"Ep","index":2,"parent":{"title":"Season","index":3},"grandparent":{"title":"Show"},"images":{"coverArt":null,"coverPoster":"https://p","thumbnail":"https://p"}}}]},
        "watchlist":{"nodes":[{"id":"w1","type":"SHOW","title":"Listed","year":2026,"images":{"coverPoster":"https://w"}}]},
        "following":{"nodes":[{"username":"teg.7","displayName":"","avatar":"https://t"}]},
        "reviews":{"nodes":[{"date":"2026-12-05T10:00:00Z","rating":7,"metadataItem":{"id":"m1","type":"MOVIE","title":"Film","index":0,"parent":null,"grandparent":null,"images":{"coverPoster":"https://f"}}},{"date":null}]}}}}""",
    )

    @Test fun readsTheProfile() {
        val p = PlexProfile.parse(reply)!!
        assertEquals("Name", p.name)
        assertEquals("2023", p.joined)
        assertEquals(81, p.followers)
        assertEquals("4.1K", p.episodes)
        assertEquals("Show", p.history[0].name)
        assertEquals("S3 • E2", p.history[0].detail)
        assertEquals("plex://episode/e1", p.history[0].guid)
        assertEquals(1, p.reviews.size)
        assertEquals(3.5f, p.reviews[0].stars)
        assertEquals("", p.reviews[0].text)
        assertEquals("plex://show/w1", p.watchlist[0].guid)
        assertEquals("teg.7", p.follows[0].name)
    }

    @Test fun noUserIsNoPage() = assertNull(PlexProfile.parse(JSONObject("""{"errors":[{}],"data":null}""")))
}
