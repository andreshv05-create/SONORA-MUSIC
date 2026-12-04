package app.sonora.extension

/** Qué es una extensión. Solo las tres primeras se pueden instalar: son datos o proveedores del APK. */
enum class ExtensionKind {
    /** Manifiesto declarativo de una API REST. */
    MANIFEST,

    /** Dirección de un feed, lista, índice o servidor. */
    SOURCE,

    /** Proveedor Kotlin incluido en la app. */
    NATIVE,

    /** Código ejecutable. Nunca se descarga. */
    CODE,

    UNKNOWN,
}

enum class RegistryFormat {
    /** `{"sonora_registry": 1, ...}` */
    SONORA,

    /** Registro de otra aplicación: solo se puede explorar. */
    FOREIGN,
}

data class ExtensionEntry(
    val id: String,
    val name: String,
    val version: String,
    val kind: ExtensionKind,
    /** Manifiesto o fuente. Siempre null en registros ajenos: sus paquetes no se descargan. */
    val url: String? = null,
    val sha256: String? = null,
    /** Solo para [ExtensionKind.NATIVE]: identificador del proveedor incluido en la app. */
    val provider: String? = null,
    val license: String? = null,
    val description: String = "",
    val category: String = "",
    val tags: List<String> = emptyList(),
    val iconUrl: String? = null,
    val minAppVersion: String? = null,
    val updatedAt: String? = null,
)

data class ExtensionRegistry(
    val name: String,
    val format: RegistryFormat,
    val entries: List<ExtensionEntry>,
    /** Entradas descartadas por no tener identificador válido o repetirlo. */
    val discarded: Int = 0,
)

enum class Compatibility {
    COMPATIBLE,
    NEEDS_NEWER_APP,
    INCOMPATIBLE,
    NOT_AUTHORIZED,
}

/** Motivo concreto; cada uno determina un estado. El texto que ve el usuario lo pone la interfaz. */
enum class Reason(val status: Compatibility) {
    COMMERCIAL_SERVICE(Compatibility.NOT_AUTHORIZED),
    CODE(Compatibility.INCOMPATIBLE),
    FOREIGN_REGISTRY(Compatibility.INCOMPATIBLE),
    UNKNOWN_KIND(Compatibility.INCOMPATIBLE),
    BAD_VERSION(Compatibility.INCOMPATIBLE),
    MISSING_URL(Compatibility.INCOMPATIBLE),
    ADDRESS_NOT_ALLOWED(Compatibility.INCOMPATIBLE),
    MISSING_HASH(Compatibility.INCOMPATIBLE),
    BAD_HASH(Compatibility.INCOMPATIBLE),
    HASH_MISMATCH(Compatibility.INCOMPATIBLE),
    BAD_CONTENT(Compatibility.INCOMPATIBLE),
    UNKNOWN_PROVIDER(Compatibility.INCOMPATIBLE),
    NEWER_APP(Compatibility.NEEDS_NEWER_APP),
}

data class Evaluation(
    val reasons: Set<Reason>,
    /** Dirección absoluta ya validada, si la entrada tiene una y se puede usar. */
    val url: String? = null,
    /** Dominio al que se conectará; se muestra en los permisos. */
    val domain: String? = null,
    /** Sin licencia declarada solo se puede reproducir. Además cada pista debe autorizar su descarga. */
    val mayDownload: Boolean = false,
) {
    val status: Compatibility = reasons.maxOfOrNull { it.status } ?: Compatibility.COMPATIBLE
    val installable: Boolean get() = status == Compatibility.COMPATIBLE
}
