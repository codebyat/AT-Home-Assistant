package dev.at.robot

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PicturesTest {
    @Test fun skipsDisambiguationAndMatchesKindHint() {
        val json = """
        {
          "1": {
            "index": 1,
            "title": "Apple Inc.",
            "terms": {"description": ["American multinational technology company"]},
            "thumbnail": {"source": "https://upload.wikimedia.org/330px-Apple_logo.png"},
            "extract": "Apple Inc. is an American technology company."
          },
          "2": {
            "index": 2,
            "title": "Apple",
            "terms": {"description": ["edible fruit of an apple tree"]},
            "thumbnail": {"source": "https://upload.wikimedia.org/330px-Red_Apple.jpg"},
            "extract": "An apple is a round, edible fruit produced by an apple tree."
          },
          "3": {
            "index": 3,
            "title": "Apple (disambiguation)",
            "pageprops": {"disambiguation": ""},
            "thumbnail": {"source": "https://upload.wikimedia.org/330px-Disambig.svg"},
            "extract": "Apple may refer to..."
          }
        }
        """.trimIndent()
        val picked = Pictures.pickWikiCandidate(JSONObject(json), "apple", "fruit")
        assertEquals("Apple", picked?.title)
        assertEquals("https://upload.wikimedia.org/500px-Red_Apple.jpg", picked?.thumbUrl)
    }

    @Test fun rejectsSvgPdfMapsFromCommonsAndPicksRealPhoto() {
        val json = """
        {
          "10": {
            "index": 1,
            "title": "File:Jaguar_distribution_map.svg",
            "imageinfo": [{"thumburl": "https://upload.wikimedia.org/500px-Jaguar_map.svg.png"}]
          },
          "11": {
            "index": 2,
            "title": "File:Standing_jaguar_animal.jpg",
            "imageinfo": [{"thumburl": "https://upload.wikimedia.org/500px-Standing_jaguar.jpg"}]
          }
        }
        """.trimIndent()
        assertFalse(Pictures.isGoodPhotoUrl("https://example.com/a.svg", allowSymbol = false))
        assertFalse(Pictures.isGoodPhotoUrl("https://example.com/scan.pdf", allowSymbol = false))
        assertTrue(Pictures.isGoodPhotoUrl("https://example.com/photo.jpg", allowSymbol = false))
        assertEquals("https://upload.wikimedia.org/500px-Standing_jaguar.jpg",
            Pictures.pickCommonsUrl(JSONObject(json), "jaguar", "animal"))
        assertNull(Pictures.pickCommonsUrl(null, "jaguar", "animal"))
    }
}
