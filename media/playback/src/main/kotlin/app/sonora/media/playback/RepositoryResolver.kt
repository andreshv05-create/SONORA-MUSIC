package app.sonora.media.playback

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.ResolvingDataSource
import app.sonora.repository.manager.RepositoryManager
import java.io.File
import java.io.IOException
import java.net.URI

/** Convierte `sonora://<repositorio>/<canción>` en la petición real justo antes de cargar. */
@OptIn(UnstableApi::class)
internal class RepositoryResolver(context: Context) : ResolvingDataSource.Resolver {
    private val repositories by lazy { RepositoryManager.get(context) }

    // Se llama en el hilo de carga, no en el principal.
    override fun resolveDataSpec(dataSpec: DataSpec): DataSpec {
        val uri = dataSpec.uri
        if (uri.scheme != "sonora") return dataSpec
        val repository = uri.host?.toLongOrNull() ?: throw IOException("Dirección no válida")
        val song = uri.lastPathSegment ?: throw IOException("Dirección no válida")
        val request = repositories.resolve(repository, song)
        val target = if (request.url.startsWith("file:")) {
            Uri.fromFile(File(URI(request.url)))
        } else {
            Uri.parse(request.url)
        }
        return dataSpec.buildUpon().setUri(target).setHttpRequestHeaders(request.headers).build()
    }
}
