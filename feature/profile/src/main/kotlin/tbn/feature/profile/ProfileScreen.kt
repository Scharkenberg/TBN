package tbn.feature.profile

import android.content.Intent
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.automirrored.rounded.Chat
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.exoplayer.source.MediaSource
import coil3.compose.AsyncImage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import tbn.core.Comment
import tbn.core.Photo
import tbn.core.Presence
import tbn.core.Profile
import tbn.core.Profiles
import tbn.core.SiteError
import tbn.design.*

class ProfileViewModel(private val profiles: Profiles, private val uid: String) : ViewModel() {
    val profile = MutableStateFlow<Profile?>(null)
    val error = MutableStateFlow<String?>(null)
    val notice = MutableStateFlow<String?>(null)
    val busy = MutableStateFlow(false)
    /** null while asking the site. */
    val canComment = MutableStateFlow<Boolean?>(null)
    val flashTexts = MutableStateFlow<List<Pair<String, String>>?>(null)
    val large = MutableStateFlow<Map<String, String>?>(null)
    val map = MutableStateFlow<Pair<Double, Double>?>(null)

    init {
        load()
    }

    fun load() = guarded(error) { profile.value = profiles.profile(uid) }

    /** One action at a time; [busy] covers it. */
    private fun action(block: suspend () -> Unit) {
        if (busy.value) return
        busy.value = true
        guarded(error) { block() }.invokeOnCompletion { busy.value = false }
    }

    fun more() = action {
        val (list, more) = profiles.moreComments(uid, profile.value!!.comments.size)
        profile.update { it!!.copy(comments = it.comments + list, moreComments = more) }
    }

    fun toggleFavorite() = action {
        val on = profiles.toggleFavorite(uid)
        profile.update { it!!.copy(member = it.member.copy(favorite = on)) }
    }

    fun openComment() {
        canComment.value = null
        guarded(error) { canComment.value = profiles.canComment(uid) }
    }

    fun comment(text: String, onDone: () -> Unit) = action {
        profiles.comment(uid, text)
        onDone()
        profile.value = profiles.profile(uid)
    }

    fun loadFlashTexts() = guarded(error) { flashTexts.value = profiles.flashTexts(uid) }

    fun flash(textId: String) = action {
        profiles.flash(uid, textId)
        notice.value = "Flash sent"
    }

    fun block(onDone: () -> Unit) = action {
        profiles.block(uid)
        onDone()
    }

    fun report(type: String, message: String, mine: Boolean?) = action {
        profiles.report(uid, type, message, mine)
        notice.value = "Report sent"
    }

    fun deleteComment(c: Comment) = action {
        profiles.deleteComment(c.id, uid)
        profile.update { it!!.copy(comments = it.comments - c) }
    }

    fun showOnMap() = action {
        val at = profiles.location(uid)
        if (at == null) notice.value = "Location hidden" else map.value = at
    }

    suspend fun shareLink() = profiles.shareLink()

    suspend fun videoUrl(photo: Photo) = profiles.videoUrl(photo)

    /** What Save downloads: the MP4, or the gallery's full-size photo, never the shown fallback. */
    suspend fun fullUrl(photo: Photo): String = if (photo.video) profiles.videoUrl(photo)
    else (large.value ?: profiles.largePhotos(uid).also { large.value = it })[photo.uid] ?: throw SiteError("Not available")

    fun loadLarge() {
        if (large.value == null) guarded(error) { large.value = profiles.largePhotos(uid) }
    }
}

private sealed interface Prompt {
    data object Flash : Prompt
    data object Block : Prompt
    data object Report : Prompt
    data object Write : Prompt
    class DeleteComment(val c: Comment) : Prompt
}

@Composable
fun ProfileScreen(
    profiles: Profiles,
    uid: String,
    mediaSources: (Boolean) -> MediaSource.Factory,
    distanceOf: suspend (String) -> String?,
    onBack: () -> Unit,
    onMessage: (String) -> Unit,
    onShowOnMap: (Double, Double) -> Unit,
    onHashtag: (String) -> Unit,
) {
    val vm = viewModel(key = "profile$uid") { ProfileViewModel(profiles, uid) }
    OnDiscreetChange { vm.load() }
    val distance by produceState<String?>(null, uid) { attempt({}) { value = distanceOf(uid) } }
    val profile by vm.profile.collectAsStateWithLifecycle()
    val error by vm.error.collectAsStateWithLifecycle()
    val notice by vm.notice.collectAsStateWithLifecycle()
    val map by vm.map.collectAsStateWithLifecycle()
    val p = LocalPalette.current
    var prompt by remember { mutableStateOf<Prompt?>(null) }
    var viewing by rememberSaveable { mutableStateOf<Int?>(null) }
    LaunchedEffect(map) {
        map?.let { (lat, lng) ->
            vm.map.value = null
            onShowOnMap(lat, lng)
        }
    }
    Column(Modifier.fillMaxSize().background(p.background)) {
        val pr = profile
        ProfileTopBar(vm, pr, onBack, onMessage) { prompt = it }
        Notice(notice) { vm.notice.value = null }
        val e = error
        when {
            pr == null && e != null -> ErrorState(e, vm::load, Modifier.fillMaxSize())
            pr == null -> LoadingState()
            else -> {
                Notice(e, error = true)
                ProfileBody(vm, pr, distance, onHashtag, {
                    vm.loadLarge()
                    viewing = it
                }) { prompt = it }
            }
        }
    }
    val pr = profile
    viewing?.let { start -> if (pr != null) Viewer(vm, pr, start, mediaSources) { viewing = null } }
    ProfilePrompts(vm, pr, prompt, onBack) { prompt = null }
}

@Composable
private fun ProfileTopBar(vm: ProfileViewModel, pr: Profile?, onBack: () -> Unit, onMessage: (String) -> Unit, onPrompt: (Prompt) -> Unit) {
    val p = LocalPalette.current
    val context = LocalContext.current
    val busy by vm.busy.collectAsStateWithLifecycle()
    var menu by remember { mutableStateOf(false) }
    var sharing by remember { mutableStateOf(false) }
    if (sharing) LaunchedEffect(Unit) {
        try {
            attempt({ vm.error.value = it }) {
                context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, vm.shareLink()), null))
            }
        } finally {
            sharing = false
        }
    }
    fun pick(action: () -> Unit): () -> Unit = {
        menu = false
        action()
    }
    TopBar(pr?.member?.name.orEmpty(), onBack, loading = busy) {
        if (pr == null) return@TopBar
        if (pr.self) IconAction(Icons.Rounded.Share, "Share", { sharing = true }, enabled = !sharing)
        else {
            val fav = pr.member.favorite
            IconAction(
                if (fav) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder, if (fav) "Remove from favorites" else "Add to favorites",
                vm::toggleFavorite, tint = if (fav) p.accent else p.text, enabled = !busy,
            )
            IconAction(Icons.AutoMirrored.Rounded.Chat, "Message", { onMessage(pr.member.uid) })
            Box {
                IconAction(Icons.Rounded.MoreVert, "More", { menu = true })
                CompactMenu(menu, { menu = false }) {
                    MenuItem("Send a flash", null, pick {
                        vm.loadFlashTexts()
                        onPrompt(Prompt.Flash)
                    })
                    MenuItem("Show on map", null, pick(vm::showOnMap))
                    MenuItem("Block", null, pick { onPrompt(Prompt.Block) }, destructive = true)
                    MenuItem("Report", null, pick { onPrompt(Prompt.Report) })
                }
            }
        }
    }
}

@Composable
private fun ProfileBody(vm: ProfileViewModel, pr: Profile, distance: String?, onHashtag: (String) -> Unit, onView: (Int) -> Unit, onPrompt: (Prompt) -> Unit) {
    // The own profile shows the testimonials a notification announced.
    if (pr.self) ClearNotification(NotificationTag.COMMENTS)
    val p = LocalPalette.current
    val busy by vm.busy.collectAsStateWithLifecycle()
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = Space.lg + LocalBottomInset.current)) {
        item { Photos(pr, onView) }
        item { Details(pr, distance, onHashtag) }
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SectionHeader("Testimonials", Modifier.weight(1f))
                if (!pr.self) IconAction(Icons.Rounded.EditNote, "Write a testimonial", {
                    vm.openComment()
                    onPrompt(Prompt.Write)
                }, tint = p.textSecondary)
            }
        }
        items(pr.comments, key = { it.id }) { c -> CommentRow(c) { onPrompt(Prompt.DeleteComment(c)) } }
        if (pr.moreComments) item {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text(
                    "More testimonials", Modifier.clickable(enabled = !busy, onClick = vm::more).padding(Space.md),
                    color = p.accent, style = MaterialTheme.typography.labelLarge,
                )
            }
        }
    }
}

@Composable
private fun Photos(pr: Profile, onView: (Int) -> Unit) {
    val p = LocalPalette.current
    val pager = rememberPagerState { pr.photos.size.coerceAtLeast(1) }
    Box(Modifier.fillMaxWidth().aspectRatio(1f).background(p.media)) {
        HorizontalPager(pager, Modifier.fillMaxSize()) { i ->
            val photo = pr.photos.getOrNull(i)
            Box(Modifier.clickable(enabled = photo != null) { onView(i) }) {
                AsyncImage(photo?.url ?: pr.member.avatar, "Photo ${i + 1} of ${pr.photos.size}", Modifier.fillMaxSize().discreet(LocalUiPrefs.current.discreet.on, p.media), contentScale = ContentScale.Crop)
                if (photo?.video == true) Icon(
                    Icons.Rounded.PlayArrow, "Video", Modifier.align(Alignment.Center).size(44.dp).background(p.scrim, CircleShape).padding(Space.sm), tint = p.onMedia,
                )
            }
        }
        if (pr.photos.size > 1) Text(
            "${pager.currentPage + 1}/${pr.photos.size}",
            Modifier.align(Alignment.BottomEnd).padding(Space.md).background(p.scrim, RoundedCornerShape(Radius.sm)).padding(horizontal = Space.sm, vertical = 1.dp),
            color = p.onMedia, style = MaterialTheme.typography.labelSmall,
        )
    }
}

@Composable
private fun Details(pr: Profile, distance: String?, onHashtag: (String) -> Unit) {
    val p = LocalPalette.current
    val m = pr.member
    val invisible = pr.self && m.presence == Presence.Offline
    Column(Modifier.padding(horizontal = Space.row, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            NameAge(m.name, m.age, Modifier.weight(1f, false), MaterialTheme.typography.titleLarge)
            if (m.certified) Icon(Icons.Rounded.Verified, "Certified", Modifier.padding(start = Space.sm).size(IconSize.sm), tint = p.online)
        }
        Row(
            Modifier.clearAndSetSemantics { contentDescription = listOf(if (invisible) "Invisible" else m.presence.label(), m.lastSeen, m.city).filter { it.isNotEmpty() }.joinToString(", ") },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            StatusDot(m.presence)
            Spacer(Modifier.width(6.dp))
            Text(
                listOf(if (invisible) "Invisible" else seenLabel(m).ifEmpty { m.presence.label() }, m.city).filter { it.isNotEmpty() }.joinToString(" · "),
                style = MaterialTheme.typography.bodySmall, color = p.textSecondary,
            )
        }
        FlowRow(Modifier.padding(top = Space.xxs), horizontalArrangement = Arrangement.spacedBy(5.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            // Always there on someone else's profile: the distance, or that the member shares no position.
            if (!pr.self) Chip(distance ?: "Distance hidden", emphasis = distance != null)
            listOf(m.pumping, m.mobility, pr.serology.substringAfter(": ")).filter { it.isNotEmpty() }.forEach {
                Chip(it)
            }
        }
        if (m.presentation.isNotEmpty()) HashtagText(m.presentation, onHashtag, Modifier.padding(top = Space.xs), MaterialTheme.typography.bodyMedium)
    }
}

/** Waits for the full-size URLs so the pages do not swap images while shown. */
@Composable
private fun Viewer(vm: ProfileViewModel, pr: Profile, start: Int, mediaSources: (Boolean) -> MediaSource.Factory, onDismiss: () -> Unit) {
    val large by vm.large.collectAsStateWithLifecycle()
    val error by vm.error.collectAsStateWithLifecycle()
    val l = large
    when {
        l != null || error != null -> MediaViewer(
            pr.photos.map { MediaPage(l?.get(it.uid) ?: it.url, it.video) }, start, mediaSources, onDismiss,
            resolveVideo = { vm.videoUrl(pr.photos[it]) }, saveUrl = { vm.fullUrl(pr.photos[it]) },
        )
        else -> LoadingDialog(onDismiss)
    }
}

@Composable
private fun ProfilePrompts(vm: ProfileViewModel, pr: Profile?, prompt: Prompt?, onBack: () -> Unit, onDone: () -> Unit) {
    when (prompt) {
        Prompt.Flash -> {
            val texts by vm.flashTexts.collectAsStateWithLifecycle()
            val error by vm.error.collectAsStateWithLifecycle()
            LaunchedEffect(error) { if (error != null && texts == null) onDone() }
            var chosen by remember { mutableStateOf<String?>(null) }
            TbnDialog("Send a flash", onDone, confirm = "Send", confirmEnabled = chosen != null, onConfirm = {
                vm.flash(chosen!!)
                onDone()
            }) {
                texts?.let { ChoiceList(it, chosen, { id -> chosen = id }) } ?: LoadingState(Modifier.height(120.dp))
            }
        }
        Prompt.Block -> TbnDialog("Block ${pr?.member?.name.orEmpty()}?", onDone, confirm = "Block", destructive = true, onConfirm = {
            onDone()
            vm.block(onBack)
        })
        Prompt.Report -> ReportDialog(onDone) { type, message, mine ->
            vm.report(type, message, mine)
            onDone()
        }
        Prompt.Write -> WriteDialog(vm, onDone)
        is Prompt.DeleteComment -> TbnDialog("Delete testimonial?", onDone, confirm = "Delete", destructive = true, onConfirm = {
            vm.deleteComment(prompt.c)
            onDone()
        })
        null -> {}
    }
}

@Composable
private fun WriteDialog(vm: ProfileViewModel, onDone: () -> Unit) {
    val can by vm.canComment.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val error by vm.error.collectAsStateWithLifecycle()
    var text by rememberSaveable { mutableStateOf("") }
    TbnDialog(
        "Testimonial", onDone,
        confirm = if (can == true) "Publish" else null,
        confirmEnabled = text.isNotBlank() && !busy,
        onConfirm = { vm.comment(text.trim(), onDone) },
        text = if (can == false) "Chat with this member first" else null,
    ) {
        when (can) {
            null -> LoadingState(Modifier.height(120.dp))
            true -> {
                CompactField(text, { text = it }, "Testimonial", singleLine = false, maxLines = 6)
                error?.let { Text(it, Modifier.padding(top = Space.xs), color = LocalPalette.current.error, style = MaterialTheme.typography.bodySmall) }
            }
            false -> {}
        }
    }
}

@Composable
private fun CommentRow(c: Comment, onDelete: () -> Unit) {
    val p = LocalPalette.current
    Row(Modifier.fillMaxWidth().padding(start = Space.row, end = if (c.deletable) Space.xxs else Space.row, top = Space.sm, bottom = Space.sm)) {
        Avatar(c.avatar, null, 36.dp)
        Column(Modifier.weight(1f).padding(start = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                NameAge(c.name, c.age, Modifier.weight(1f), uid = c.userUid.ifEmpty { null })
                Text(c.ago, style = MaterialTheme.typography.labelSmall, color = p.textSecondary)
            }
            Text(c.text, style = MaterialTheme.typography.bodyMedium)
        }
        if (c.deletable) IconAction(Icons.Rounded.Delete, "Delete testimonial", onDelete, tint = p.textSecondary)
    }
}
