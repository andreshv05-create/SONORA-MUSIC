package app.sonora.extension

import java.net.InetAddress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CompatibilityPolicyTest {
    private val resolved = mutableListOf<String>()
    private val policy = CompatibilityPolicy("0.9.0", setOf("jellyfin")) { host ->
        resolved += host
        listOf(InetAddress.getByName(if (host == "interno.test") "192.168.1.1" else "93.184.216.34"))
    }
    private val hash = "a".repeat(64)
    private val manifest = ExtensionEntry("m", "M", "1.0", ExtensionKind.MANIFEST, url = "m.json", sha256 = hash)
    private val source = ExtensionEntry("s", "S", "1.0", ExtensionKind.SOURCE, url = "https://musica.test/feed")
    private val native = ExtensionEntry("n", "N", "1.0", ExtensionKind.NATIVE, provider = "jellyfin")

    private fun evaluate(entry: ExtensionEntry, allowHttp: Boolean = false, base: String = "https://r.test/a/registry.json") =
        policy.evaluate(entry, RegistryFormat.SONORA, base, allowHttp)

    private fun assertRejected(reason: Reason, entry: ExtensionEntry) {
        val result = evaluate(entry)
        assertEquals(setOf(reason), result.reasons)
        assertEquals(reason.status, result.status)
        assertFalse(result.installable)
        assertNull(result.url)
        assertFalse(result.mayDownload)
    }

    @Test
    fun manifestIsCompatibleAndItsAddressIsResolved() {
        val result = evaluate(manifest)
        assertEquals(Compatibility.COMPATIBLE, result.status)
        assertEquals("https://r.test/a/m.json" to "r.test", result.url to result.domain)
    }

    @Test
    fun sourceIsCompatibleWithoutHash() {
        assertTrue(evaluate(source).installable)
        assertEquals("musica.test", evaluate(source).domain)
    }

    @Test
    fun nativeProviderIncludedInTheApkIsCompatible() {
        assertTrue(evaluate(native).installable)
    }

    @Test
    fun downloadNeedsADeclaredLicense() {
        assertFalse(evaluate(source).mayDownload)
        assertTrue(evaluate(source.copy(license = "CC-BY-4.0")).mayDownload)
    }

    @Test
    fun codeIsNeverInstallable() {
        assertRejected(Reason.CODE, source.copy(kind = ExtensionKind.CODE))
        assertRejected(Reason.CODE, source.copy(url = "https://musica.test/x.sflx"))
        assertRejected(Reason.CODE, manifest.copy(url = "adaptador.js"))
    }

    @Test
    fun foreignRegistryIsOnlyForBrowsing() {
        val result = policy.evaluate(source, RegistryFormat.FOREIGN, "https://r.test/registry.json")
        assertEquals(Compatibility.INCOMPATIBLE, result.status)
        assertEquals(setOf(Reason.FOREIGN_REGISTRY, Reason.CODE), result.reasons)
        assertTrue(resolved.isEmpty())
    }

    @Test
    fun unknownKind() = assertRejected(Reason.UNKNOWN_KIND, source.copy(kind = ExtensionKind.UNKNOWN))

    @Test
    fun badVersions() {
        assertRejected(Reason.BAD_VERSION, source.copy(version = ""))
        assertRejected(Reason.BAD_VERSION, source.copy(version = "ultima"))
        assertRejected(Reason.BAD_VERSION, source.copy(minAppVersion = "pronto"))
    }

    @Test
    fun missingAddressAndHash() {
        assertRejected(Reason.MISSING_URL, source.copy(url = null))
        assertRejected(Reason.MISSING_URL, manifest.copy(url = null))
        assertRejected(Reason.MISSING_HASH, manifest.copy(sha256 = null))
        assertRejected(Reason.BAD_HASH, manifest.copy(sha256 = "abc"))
    }

    @Test
    fun addressesIntoTheLocalNetworkOrWithoutEncryptionAreBlocked() {
        assertRejected(Reason.ADDRESS_NOT_ALLOWED, source.copy(url = "https://interno.test/feed"))
        assertRejected(Reason.ADDRESS_NOT_ALLOWED, source.copy(url = "http://musica.test/feed"))
        assertRejected(Reason.ADDRESS_NOT_ALLOWED, source.copy(url = "file:///sdcard/x"))
    }

    @Test
    fun aRegistryOnTheUsersOwnServerMayUseHttpOnThatHostOnly() {
        val base = "http://192.168.1.5:8800/registry.json"
        assertTrue(evaluate(manifest, allowHttp = true, base = base).installable)
        assertFalse(evaluate(manifest, allowHttp = false, base = base).installable)
        assertFalse(evaluate(source.copy(url = "http://musica.test/f"), allowHttp = true, base = base).installable)
    }

    @Test
    fun commercialServicesAreNotAuthorizedAndNotEvenLookedUp() {
        listOf(
            "https://api.spotify.com/v1", "https://listen.tidal.com/x", "https://www.qobuz.com/api",
            "https://api.deezer.com", "https://music.apple.com/x", "https://music.amazon.com.mx/x",
            "https://music.youtube.com/x", "https://api-v2.soundcloud.com", "https://x.bandcamp.com",
        ).forEach { assertRejected(Reason.COMMERCIAL_SERVICE, source.copy(url = it)) }
        assertRejected(Reason.COMMERCIAL_SERVICE, native.copy(url = "https://tidal.com"))
        assertTrue(resolved.isEmpty())
        // Parecerse en el nombre no basta.
        assertTrue(evaluate(source.copy(url = "https://notidal.com/feed")).installable)
        assertTrue(evaluate(source.copy(url = "https://developer.apple.com/feed")).installable)
    }

    @Test
    fun unknownNativeProvider() = assertRejected(Reason.UNKNOWN_PROVIDER, native.copy(provider = "nuevo"))

    @Test
    fun newerAppRequired() {
        assertRejected(Reason.NEWER_APP, source.copy(minAppVersion = "1.0.0"))
        assertRejected(Reason.NEWER_APP, native.copy(provider = "nuevo", minAppVersion = "1.0.0"))
        assertTrue(evaluate(source.copy(minAppVersion = "0.9")).installable)
    }

    @Test
    fun theStrictestStatusWinsAndEveryReasonIsReported() {
        val result = evaluate(source.copy(url = "https://tidal.com/x", version = "x", minAppVersion = "2.0"))
        assertEquals(Compatibility.NOT_AUTHORIZED, result.status)
        assertEquals(setOf(Reason.BAD_VERSION, Reason.NEWER_APP, Reason.COMMERCIAL_SERVICE), result.reasons)
    }

    @Test
    fun downloadedManifestMustMatchItsHashAndFormat() {
        val content = """{"sonora_manifest":1}""".toByteArray()
        val entry = manifest.copy(sha256 = CompatibilityPolicy.sha256(content).uppercase())
        assertTrue(policy.verify(entry, content).isEmpty())
        assertEquals(setOf(Reason.HASH_MISMATCH), policy.verify(entry, content + 32))
        val other = "no es json".toByteArray()
        assertEquals(setOf(Reason.BAD_CONTENT), policy.verify(entry.copy(sha256 = CompatibilityPolicy.sha256(other)), other))
        assertEquals(setOf(Reason.MISSING_HASH), policy.verify(manifest.copy(sha256 = null), content))
        // Valor conocido de SHA-256 para "abc".
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            CompatibilityPolicy.sha256("abc".toByteArray()),
        )
    }

    @Test
    fun updatesCompareVersionsNumerically() {
        assertTrue(Versions.isUpdate("1.9", "1.10"))
        assertTrue(Versions.isUpdate("1.0.0-beta", "1.0.0"))
        assertFalse(Versions.isUpdate("1.0", "1.0.0"))
        assertFalse(Versions.isUpdate("2.0", "1.9"))
        assertFalse(Versions.isUpdate("1.0", "basura"))
    }
}
