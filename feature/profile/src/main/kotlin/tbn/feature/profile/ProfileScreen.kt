package tbn.feature.profile

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Chat
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Verified
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.exoplayer.source.MediaSource
import coil3.compose.AsyncImage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import tbn.core.Comment
import tbn.core.Photo
import tbn.core.Presence
import tbn.core.Profile
import tbn.core.Profiles
import tbn.core.friendly
import tbn.design.Avatar
import tbn.design.CompactField
import tbn.design.CompactMenu
import tbn.design.ErrorState
import tbn.design.HideNav
import tbn.design.IconAction
import tbn.design.LocalBottomInset
import tbn.design.LocalPalette
import tbn.design.MediaPage
import tbn.design.MediaViewer
import tbn.design.MenuItem
import tbn.design.NameAge
import tbn.design.Notice
import tbn.design.Progress
import tbn.design.Radius
import tbn.design.ReportDialog
import tbn.design.SectionHeader
import tbn.design.Space
import tbn.design.StatusDot
import tbn.design.TbnDialog
import tbn.design.TopBar
import tbn.design.guarded
import tbn.design.label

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
    onBack: () -> Unit,
    onMessage: (String) -> Unit,
    onShowOnMap: (Double, Double) -> Unit,
) {
    HideNav()
    val vm = viewModel(key = "profile$uid") { ProfileViewModel(profiles, uid) }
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
            pr == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Progress() }
            else -> {
                Notice(e, error = true)
                ProfileBody(vm, pr, {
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
            context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, vm.shareLink()), null))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            vm.error.value = e.friendly()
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
                    MenuItem("Block", null, pick { onPrompt(Prompt.Block) })
                    MenuItem("Report", null, pick { onPrompt(Prompt.Report) }, destructive = true)
                }
            }
        }
    }
}

@Composable
private fun ProfileBody(vm: ProfileViewModel, pr: Profile, onView: (Int) -> Unit, onPrompt: (Prompt) -> Unit) {
    val p = LocalPalette.current
    val busy by vm.busy.collectAsStateWithLifecycle()
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = Space.lg + LocalBottomInset.current)) {
        item { Photos(pr, onView) }
        item { Details(pr) }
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
                AsyncImage(photo?.url ?: pr.member.avatar, "Photo ${i + 1} of ${pr.photos.size}", Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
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
private fun Details(pr: Profile) {
    val p = LocalPalette.current
    val m = pr.member
    val invisible = pr.self && m.presence == Presence.Offline
    Column(Modifier.padding(horizontal = Space.row, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            NameAge(m.name, m.age, Modifier.weight(1f, false), MaterialTheme.typography.titleLarge)
            if (m.certified) Icon(Icons.Rounded.Verified, "Certified", Modifier.padding(start = Space.sm).size(18.dp), tint = p.online)
        }
        Row(
            Modifier.clearAndSetSemantics { contentDescription = listOf(if (invisible) "Invisible" else m.presence.label(), m.lastSeen, m.city).filter { it.isNotEmpty() }.joinToString(", ") },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            StatusDot(m.presence)
            Spacer(Modifier.width(6.dp))
            Text(
                listOf(if (invisible) "Invisible" else m.lastSeen.ifEmpty { m.presence.label() }, m.city).filter { it.isNotEmpty() }.joinToString(" · "),
                style = MaterialTheme.typography.bodySmall, color = p.textSecondary,
            )
        }
        FlowRow(Modifier.padding(top = Space.xxs), horizontalArrangement = Arrangement.spacedBy(5.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            listOf(m.pumping, m.mobility, pr.serology.substringAfter(": ")).filter { it.isNotEmpty() }.forEach {
                Text(it, Modifier.background(p.surface3, RoundedCornerShape(Radius.sm)).padding(horizontal = 7.dp, vertical = 3.dp), style = MaterialTheme.typography.labelMedium)
            }
        }
        if (m.presentation.isNotEmpty()) Text(m.presentation, Modifier.padding(top = Space.xs), style = MaterialTheme.typography.bodyMedium)
    }
}

/** Waits for the full-size URLs so the pages do not swap images while shown. */
@Composable
private fun Viewer(vm: ProfileViewModel, pr: Profile, start: Int, mediaSources: (Boolean) -> MediaSource.Factory, onDismiss: () -> Unit) {
    val large by vm.large.collectAsStateWithLifecycle()
    val error by vm.error.collectAsStateWithLifecycle()
    val l = large
    when {
        l != null -> MediaViewer(pr.photos.map { MediaPage(l[it.uid] ?: it.url, it.video) }, start, mediaSources, onDismiss, resolveVideo = { vm.videoUrl(pr.photos[it]) })
        error != null -> MediaViewer(pr.photos.map { MediaPage(it.url, it.video) }, start, mediaSources, onDismiss, resolveVideo = { vm.videoUrl(pr.photos[it]) })
        else -> TbnDialog("Loading", onDismiss) { Progress(small = true) }
    }
}

@Composable
private fun ProfilePrompts(vm: ProfileViewModel, pr: Profile?, prompt: Prompt?, onBack: () -> Unit, onDone: () -> Unit) {
    when (prompt) {
        Prompt.Flash -> {
            val texts by vm.flashTexts.collectAsStateWithLifecycle()
            val error by vm.error.collectAsStateWithLifecycle()
            LaunchedEffect(error) { if (error != null && texts == null) onDone() }
            TbnDialog("Send a flash", onDone) {
                texts?.forEach { (id, label) ->
                    MenuItem(label, null, {
                        vm.flash(id)
                        onDone()
                    })
                } ?: Progress(small = true)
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
            null -> Progress(small = true)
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
                NameAge(c.name, c.age, Modifier.weight(1f))
                Text(c.ago, style = MaterialTheme.typography.labelSmall, color = p.textSecondary)
            }
            Text(c.text, style = MaterialTheme.typography.bodyMedium)
        }
        if (c.deletable) IconAction(Icons.Rounded.Delete, "Delete testimonial", onDelete, tint = p.textSecondary)
    }
}
