package id.ajtelektronik.pos

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AppUpdaterTest {
    private val sha = "ab".repeat(32)

    private fun json(code: Long = 19, size: Long = 10_000_000, hash: String = sha) = JSONObject()
        .put("versionCode", code).put("versionName", "0.8.4").put("file", "ajt-pos-0.8.4-19.apk")
        .put("size", size).put("sha256", hash).put("notes", "Pembaruan dari dalam aplikasi")

    @Test
    fun readsWhatTheServerPublishes() {
        val info = UpdateInfo.parse(json(hash = sha.uppercase()))
        assertEquals(UpdateInfo(19, "0.8.4", 10_000_000, sha, "Pembaruan dari dalam aplikasi"), info)
    }

    @Test
    fun notesAreOptional() {
        assertEquals("", UpdateInfo.parse(json().apply { remove("notes") }).notes)
    }

    @Test
    fun rejectsDataThatCannotBeChecked() {
        assertThrows(IllegalArgumentException::class.java) { UpdateInfo.parse(json(hash = "123")) }
        assertThrows(IllegalArgumentException::class.java) { UpdateInfo.parse(json(size = 0)) }
        assertThrows(IllegalArgumentException::class.java) { UpdateInfo.parse(json(code = 0)) }
        assertThrows(org.json.JSONException::class.java) { UpdateInfo.parse(json().apply { remove("sha256") }) }
    }
}
