package app.sonora.media.playback

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.ResolvingDataSource
import app.sonora.core.database.SonoraDatabase
import app.sonora.core.security.SecretBox
import app.sonora.provider.subsonic.AuthType
import app.sonora.provider.subsonic.SubsonicClient
import java.io.IOException

/** Convierte `sonora://<servidor>/<canción>` en la dirección real justo antes de cargar. */
@OptIn(UnstableApi::class)
internal class RepositoryResolver(context: Context) : ResolvingDataSource.Resolver {
    private val dao = SonoraDatabase.get(context).libraryDao()

    // Se llama en el hilo de carga, no en el principal.
    override fun resolveDataSpec(dataSpec: DataSpec): DataSpec {
        val uri = dataSpec.uri
        if (uri.scheme != "sonora") return dataSpec
        val repository = uri.host?.toLongOrNull()?.let(dao::repositoryBlocking)
        if (repository == null || !repository.enabled) throw IOException("Servidor no disponible")
        val secret = SecretBox.open(repository.secret) ?: throw IOException("Credenciales no disponibles")
        val song = uri.lastPathSegment ?: throw IOException("Canción no válida")
        val client = SubsonicClient(
            repository.url,
            repository.username,
            secret,
            AuthType.valueOf(repository.authType),
            repository.allowHttp,
        )
        return dataSpec.withUri(Uri.parse(client.streamUrl(song)))
    }
}
