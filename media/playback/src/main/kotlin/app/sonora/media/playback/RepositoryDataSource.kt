package app.sonora.media.playback

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.FileDataSource
import androidx.media3.datasource.TransferListener
import app.sonora.repository.api.AudioStream
import app.sonora.repository.api.MediaRequest
import app.sonora.repository.manager.RepositoryManager
import java.io.File
import java.io.IOException
import java.net.URI

/**
 * Único camino del audio. `sonora://<repositorio>/<canción>` se resuelve al cargar y se transmite con las
 * reglas de ese repositorio; lo local solo admite `file` y `content`. Se llama en el hilo de carga.
 */
@OptIn(UnstableApi::class)
internal class RepositoryDataSource(context: Context) : DataSource {
    private val repositories by lazy { RepositoryManager.get(context) }
    private val local = DefaultDataSource(context, false)
    private val file = FileDataSource()
    private val remote = RemoteDataSource()
    private var current: DataSource? = null

    override fun addTransferListener(transferListener: TransferListener) {
        local.addTransferListener(transferListener)
        file.addTransferListener(transferListener)
        remote.addTransferListener(transferListener)
    }

    override fun open(dataSpec: DataSpec): Long {
        val uri = dataSpec.uri
        if (uri.scheme != "sonora") {
            if (uri.scheme !in LOCAL) throw IOException("Dirección no permitida")
            current = local
            return local.open(dataSpec)
        }
        val repository = uri.host?.toLongOrNull() ?: throw IOException("Dirección no válida")
        val song = uri.lastPathSegment ?: throw IOException("Dirección no válida")
        val request = repositories.resolve(repository, song)
        return if (request.url.startsWith("file:")) {
            current = file
            file.open(dataSpec.buildUpon().setUri(Uri.fromFile(File(URI(request.url)))).build())
        } else {
            remote.target = repository to request
            current = remote
            remote.open(dataSpec)
        }
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
        checkNotNull(current).read(buffer, offset, length)

    override fun getUri(): Uri? = current?.uri

    override fun close() {
        try {
            current?.close()
        } finally {
            current = null
        }
    }

    private inner class RemoteDataSource : BaseDataSource(true) {
        var target: Pair<Long, MediaRequest>? = null
        private var stream: AudioStream? = null
        private var remaining = C.LENGTH_UNSET.toLong()

        override fun open(dataSpec: DataSpec): Long {
            val (repository, request) = checkNotNull(target)
            transferInitializing(dataSpec)
            val opened = repositories.audio(repository, request, dataSpec.position, dataSpec.length)
            stream = opened
            remaining = opened.length
            transferStarted(dataSpec)
            return remaining
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (length == 0) return 0
            if (remaining == 0L) return C.RESULT_END_OF_INPUT
            val wanted = if (remaining < 0) length else minOf(remaining, length.toLong()).toInt()
            val read = checkNotNull(stream).body.read(buffer, offset, wanted)
            if (read < 0) {
                // Un corte antes de tiempo se reintenta; no se da la canción por terminada.
                if (remaining > 0) throw IOException("Conexión interrumpida")
                return C.RESULT_END_OF_INPUT
            }
            if (remaining > 0) remaining -= read
            bytesTransferred(read)
            return read
        }

        override fun getUri(): Uri? = stream?.let { Uri.parse(it.url) }

        override fun close() {
            val opened = stream ?: return
            stream = null
            try {
                opened.close()
            } finally {
                transferEnded()
            }
        }
    }

    private companion object {
        val LOCAL = setOf("file", "content", "android.resource")
    }
}
