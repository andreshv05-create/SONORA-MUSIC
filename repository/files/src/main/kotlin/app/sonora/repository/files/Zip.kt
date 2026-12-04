package app.sonora.repository.files

import java.io.File
import java.io.IOException
import java.util.zip.ZipInputStream

class UnsafeArchive(message: String) : Exception(message)

data class ExtractResult(val files: Int, val excluded: Int)

/**
 * Extrae un ZIP sin salir de [target] (Zip Slip) y con topes de cantidad y tamaño (bombas ZIP).
 * Si algo no es seguro, no queda nada extraído. No ejecuta ni instala lo extraído.
 */
object Zip {
    fun extract(
        archive: File,
        target: File,
        maxEntries: Int = 5_000,
        maxBytes: Long = 2L * 1024 * 1024 * 1024,
    ): ExtractResult {
        if (target.exists()) target.deleteRecursively()
        target.mkdirs()
        var files = 0
        var excluded = 0
        var total = 0L
        var entries = 0
        try {
            ZipInputStream(archive.inputStream().buffered()).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    if (++entries > maxEntries) throw UnsafeArchive("Demasiados archivos")
                    if (entry.isDirectory) continue
                    val output = SafePath.inside(target, entry.name)
                        ?: throw UnsafeArchive("Ruta no permitida dentro del ZIP: ${entry.name.take(80)}")
                    if (ContentPolicy.excludes(entry.name)) {
                        excluded++
                        continue
                    }
                    output.parentFile!!.mkdirs()
                    output.outputStream().use { out ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val read = zip.read(buffer)
                            if (read < 0) break
                            total += read
                            if (total > maxBytes) throw UnsafeArchive("El contenido descomprimido es demasiado grande")
                            out.write(buffer, 0, read)
                        }
                    }
                    files++
                }
            }
            if (entries == 0) throw UnsafeArchive("No es un ZIP válido o está vacío")
        } catch (e: UnsafeArchive) {
            target.deleteRecursively()
            throw e
        } catch (e: IOException) {
            target.deleteRecursively()
            throw UnsafeArchive("El ZIP está dañado")
        } catch (e: IllegalArgumentException) {
            target.deleteRecursively()
            throw UnsafeArchive("El ZIP está dañado")
        }
        return ExtractResult(files, excluded)
    }
}
