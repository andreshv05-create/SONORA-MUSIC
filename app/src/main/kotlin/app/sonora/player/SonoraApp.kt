package app.sonora.player

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.sonora.media.scanner.Artist
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import app.sonora.repository.manager.RepositoryForm
import app.sonora.media.scanner.possibleDuplicates
import app.sonora.repository.api.Invite
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import app.sonora.core.database.TrackEntity
import app.sonora.core.database.folderOf
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.compose.foundation.layout.padding
import app.sonora.core.designsystem.SonoraColors

private const val PLAYER_ROUTE = "player"

@Composable
fun SonoraApp(
    viewModel: LibraryViewModel = viewModel(),
    playerViewModel: PlayerViewModel = viewModel(),
    invite: Invite? = null,
    onInviteUsed: () -> Unit = {},
) {
    val player = playerViewModel.player
    val playback by player.state.collectAsStateWithLifecycle()
    val play = { tracks: List<TrackEntity>, index: Int -> player.play(tracks, index) }
    val library by viewModel.state.collectAsStateWithLifecycle()
    val scan by viewModel.scanState.collectAsStateWithLifecycle()
    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) viewModel.addFolder(uri)
    }
    val addFolder = { folderPicker.launch(null) }
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route
    val syncing by viewModel.servers.syncing.collectAsStateWithLifecycle()
    // Una invitación solo rellena el formulario: nunca conecta ni guarda por sí sola.
    var pending by remember { mutableStateOf<Invite?>(null) }
    LaunchedEffect(invite) {
        if (invite != null) {
            pending = invite
            navController.navigate("repository/0") { launchSingleTop = true }
            onInviteUsed()
        }
    }

    Scaffold(
        bottomBar = {
            if (currentRoute != PLAYER_ROUTE) Column {
            MiniPlayer(player, playback) { navController.navigate(PLAYER_ROUTE) { launchSingleTop = true } }
            NavigationBar(containerColor = SonoraColors.Background) {
                Destination.entries.forEach { destination ->
                    NavigationBarItem(
                        selected = currentRoute == destination.route,
                        onClick = {
                            navController.navigate(destination.route) {
                                popUpTo(navController.graph.findStartDestination().id) {
                                    saveState = true
                                }
                                launchSingleTop = true
                                restoreState = true
                            }
                        },
                        icon = { Icon(painterResource(destination.icon), contentDescription = null) },
                        label = { Text(stringResource(destination.title)) },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = SonoraColors.TextPrimary,
                            selectedTextColor = SonoraColors.TextPrimary,
                            indicatorColor = SonoraColors.SurfaceHigh,
                            unselectedIconColor = SonoraColors.TextSecondary,
                            unselectedTextColor = SonoraColors.TextSecondary,
                        ),
                    )
                }
            }
            }
        },
    ) { innerPadding ->
        NavHost(
            navController = navController,
            startDestination = Destination.HOME.route,
            modifier = Modifier.padding(innerPadding),
        ) {
            val openAlbum = { id: String -> navController.navigate("album/$id") }
            // Un artista se identifica por el id de su primer álbum.
            val openArtist = { artist: Artist -> navController.navigate("artist/${artist.albums.first().id}") }
            composable(Destination.HOME.route) { HomeScreen(library, scan, addFolder, openAlbum) }
            composable(Destination.LIBRARY.route) {
                LibraryScreen(
                    library, scan, openAlbum, openArtist, play,
                    onList = { navController.navigate("list/$it") },
                    onCreateList = { viewModel.createPlaylist(it) },
                )
            }
            composable(Destination.SEARCH.route) {
                SearchScreen(
                    library, openAlbum, openArtist, play,
                    onList = { navController.navigate("list/$it") },
                    onDownload = { viewModel.servers.downloadAll(it) },
                )
            }
            composable(Destination.REPOSITORIES.route) {
                RepositoriesScreen(
                    library, viewModel.servers, syncing,
                    onEdit = {
                        pending = null
                        navController.navigate("repository/$it")
                    },
                    onDownloads = { navController.navigate("downloads") },
                    onSelect = { navController.navigate("select/$it") },
                    onFiles = { navController.navigate("files") },
                )
            }
            composable(Destination.SETTINGS.route) {
                SettingsScreen(
                    library, scan, addFolder, viewModel::removeFolder, viewModel::rescan,
                    onEqualizer = { navController.navigate("equalizer") },
                    onStats = { navController.navigate("stats") },
                    onExport = viewModel::exportBackup,
                    onImport = viewModel::importBackup,
                )
            }
            composable("repository/{id}") { entry ->
                val id = entry.arguments?.getString("id")?.toLongOrNull() ?: 0L
                val repository = library.servers.firstOrNull { it.id == id }
                val initial = remember(repository?.id, pending) {
                    val shared = pending
                    if (id == 0L && shared != null) {
                        RepositoryForm(url = shared.url, name = shared.name, owner = shared.owner, type = shared.type)
                    } else {
                        formFor(repository)
                    }
                }
                RepositoryFormScreen(initial, viewModel.servers) { navController.popBackStack() }
            }
            composable("album/{id}") { entry ->
                val id = entry.arguments?.getString("id")
                val album = library.index.albums.firstOrNull { it.id == id }
                if (album != null) {
                    val downloadable = pendingDownloads(library, album.tracks)
                    AlbumScreen(
                        album,
                        onBack = { navController.popBackStack() },
                        downloadable = downloadable.size,
                        onDownload = { viewModel.servers.downloadAll(downloadable) },
                    ) { index, shuffle -> player.play(album.tracks, index, shuffle) }
                }
            }
            composable(PLAYER_ROUTE) {
                val id = playback.current?.id
                var choosing by rememberSaveable { mutableStateOf(false) }
                val isFavorite = id != null && id in library.favorites
                PlayerScreen(
                    player,
                    playback,
                    format = library.track(id)?.let { track ->
                        listOfNotNull(library.sourceName(track), technicalInfo(track)).joinToString(" · ")
                    },
                    isFavorite = isFavorite,
                    onFavorite = { if (id != null) viewModel.setFavorite(id, !isFavorite) },
                    onAddToPlaylist = { choosing = true },
                    download = library.track(id)?.let { downloadControl(library, it, viewModel.servers) },
                    license = library.track(id)?.license,
                    lyrics = viewModel::lyrics,
                ) { navController.popBackStack() }
                if (choosing && id != null) {
                    AddToPlaylistDialog(
                        library.playlists,
                        onDismiss = { choosing = false },
                        onPick = {
                            viewModel.addToPlaylist(it, id)
                            choosing = false
                        },
                        onCreate = {
                            viewModel.createPlaylist(it, id)
                            choosing = false
                        },
                    )
                }
            }
            composable("list/{key}") { entry ->
                val key = entry.arguments?.getString("key")
                val back: () -> Unit = { navController.popBackStack() }
                val playlist = library.playlists.firstOrNull { it.id.toString() == key }
                val listed = when {
                    key == FAVORITES_KEY -> library.tracks(library.favorites)
                    playlist != null -> library.tracks(playlist.trackIds)
                    else -> emptyList()
                }
                val pendingList = pendingDownloads(library, listed)
                val downloadList = { viewModel.servers.downloadAll(pendingList) }
                when {
                    key == FAVORITES_KEY -> TrackListScreen(
                        stringResource(R.string.favorites), listed, back, play,
                        onRemove = { viewModel.setFavorite(it, false) },
                        downloadable = pendingList.size,
                        onDownload = downloadList,
                    )
                    key == HISTORY_KEY -> TrackListScreen(
                        stringResource(R.string.recently_played), library.tracks(library.history), back, play,
                    )
                    key == DUPLICATES_KEY -> TrackListScreen(
                        stringResource(R.string.possible_duplicates), possibleDuplicates(library.index.songs), back, play,
                    )
                    playlist != null -> TrackListScreen(
                        playlist.name, listed, back, play,
                        onRemove = { viewModel.removeFromPlaylist(playlist.id, it) },
                        onDelete = {
                            viewModel.deletePlaylist(playlist.id)
                            back()
                        },
                        downloadable = pendingList.size,
                        onDownload = downloadList,
                    )
                }
            }
            composable("equalizer") { EqualizerScreen { navController.popBackStack() } }
            composable("stats") { StatsScreen(library, { navController.popBackStack() }, play) }
            composable("files") { FileReposScreen { navController.popBackStack() } }
            composable("downloads") {
                DownloadsScreen(library, viewModel.servers) { navController.popBackStack() }
            }
            composable("select/{id}") { entry ->
                val folder = folderOf(entry.arguments?.getString("id")?.toLongOrNull() ?: 0L)
                val songs = library.index.songs.filter { it.folderUri == folder }
                val pendingIds = pendingDownloads(library, songs).toHashSet()
                SelectScreen(
                    stringResource(R.string.download_songs),
                    songs.filter { it.id in pendingIds },
                    onBack = { navController.popBackStack() },
                ) {
                    viewModel.servers.downloadAll(it)
                    navController.popBackStack()
                    navController.navigate("downloads")
                }
            }
            composable("artist/{id}") { entry ->
                val id = entry.arguments?.getString("id")
                val artist = library.index.artists.firstOrNull { found -> found.albums.any { it.id == id } }
                if (artist != null) ArtistScreen(artist, { navController.popBackStack() }, openAlbum)
            }
        }
    }
}
