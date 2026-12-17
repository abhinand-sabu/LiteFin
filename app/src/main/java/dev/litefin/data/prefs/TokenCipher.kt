package dev.litefin.data.prefs

import com.google.crypto.tink.Aead
import com.google.crypto.tink.integration.android.AndroidKeystoreKmsClient
import java.util.Base64
import java.security.MessageDigest

internal val Session.account: String get() = storageAlias ?: hostAccount

internal val Session.hostAccount: String get() = MessageDigest.getInstance("SHA-256")
    .digest("$primary\u0000$user".toByteArray()).joinToString("") { "%02x".format(it) }

private val key by lazy {
    AndroidKeystoreKmsClient.getOrGenerateNewAeadKey("android-keystore://litefin.session.v1")
}

internal class TokenCipher(private val cipher: Aead = key) {
    private fun Session.binding() = "LiteFin/v1\u0000$hostAccount\u0000$fallback".toByteArray()
    fun seal(session: Session): String = Base64.getEncoder().encodeToString(
        cipher.encrypt(session.token.toByteArray(), session.binding()))
    fun open(session: Session, encoded: String) =
        cipher.decrypt(Base64.getDecoder().decode(encoded), session.binding()).decodeToString()
}
