package dev.litefin

import com.google.crypto.tink.subtle.AesGcmJce
import dev.litefin.data.api.shouldReplay
import dev.litefin.data.download.fileName
import dev.litefin.data.prefs.*
import org.junit.Assert.*
import org.junit.Test
import java.security.GeneralSecurityException
import java.time.Instant

class OfflineTest {
    @Test fun dottedPortMigrationPreservesDownloadsAndRebindsToken() {
        val cipher = TokenCipher(AesGcmJce(ByteArray(32)))
        val old = Session("http://192.168.1.7.8096", "http://100.64.0.1:8096", "u", "secret")
        val encoded = cipher.seal(old)
        val fixed = old.copy(token = cipher.open(old, encoded)).repairAddresses()
        assertEquals("http://192.168.1.7:8096", fixed.primary)
        assertEquals(old.fallback, fixed.fallback)
        assertEquals(old.account, fixed.account)
        assertEquals(fixed, fixed.repairAddresses())
        assertThrows(GeneralSecurityException::class.java) { cipher.open(fixed, encoded) }
        assertEquals(old.token, cipher.open(fixed, cipher.seal(fixed)))
    }

    @Test fun recoveredEpisodesHaveStableLocalIds() {
        val item = dev.litefin.data.download.recoveredItem("Show · S03E05 · The Red Ponies.ts", "uri")
        assertEquals("S03E05", item.code)
        assertEquals("The Red Ponies", item.Name)
        assertTrue(item.Id.startsWith("local-"))
        assertEquals(item.Id, dev.litefin.data.download.recoveredItem("Another.mp4", "uri").Id)
    }

    @Test fun tokenIsRandomizedAuthenticatedAndBoundToAccountAndHosts() {
        val cipher = TokenCipher(AesGcmJce(ByteArray(32)))
        val s = Session("https://one", "https://two", "u", "test-secret")
        val v = cipher.seal(s)
        assertNotEquals(v, cipher.seal(s))
        assertEquals(s.token, cipher.open(s, v))
        for (wrong in listOf(s.copy(user="x"), s.copy(primary="https://other"), s.copy(fallback=""))) {
            assertThrows(GeneralSecurityException::class.java) { cipher.open(wrong, v) }
        }
        assertThrows(GeneralSecurityException::class.java) {
            cipher.open(s, (if (v[0] == 'A') "B" else "A") + v.drop(1))
        }
    }

    @Test fun newerServerPlaybackWins() {
        val saved = Instant.parse("2025-03-01T00:00:00Z").toEpochMilli()
        assertTrue(shouldReplay(saved, null))
        assertTrue(shouldReplay(saved, "2025-02-28T23:55:00Z"))
        assertFalse(shouldReplay(saved, "2025-03-01T00:05:00Z"))
    }

    @Test fun filenamesAreBoundedAndCannotEscapeFolder() {
        assertEquals("Video.mp4", fileName("..", "mp4"))
        assertFalse(fileName("../a/b", "mkv").contains('/'))
        assertEquals(60, fileName("a".repeat(500), "mkv").length)
    }
}
