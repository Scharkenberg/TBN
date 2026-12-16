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
import androidx.lifecycle.viewModelScope
import androidx.media3.exoplayer.source.MediaSource
import coil3.compose.AsyncImage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import tbn.core.Comment
import tbn.core.Photo
import tbn.core.Presence
import tbn.core.Profile
import tbn.core.Profiles
import tbn.core.SiteError
import tbn.design.*

class ProfileViewModel(private val profiles: Profiles, private val uid: String) : ViewModel() {
    val profile = MutableStateFlow(profiles.seen[uid])
    val error = MutableStateFlow<String?>(null)
    val notice = MutableStateFlow<String?>(null)
    val busy = MutableStateFlow(false)
    /** null while asking the site. */
    val canComment = MutableStateFlow<Boolean?>(null)
    val large = MutableStateFlow<Map<String, String>?>(null)

    init {
        load()
        // Every change (a load, a favorite, more testimonials) is what shows next time.
        viewModelScope.launch { profile.collect { p -> if (p != null) profiles.seen[uid] = p } }
    }

    fun load() = guarded(error) { profile.value = profiles.profile(uid) }

    /** One action at a time; [busy] covers it. */
    private val work = task(error, busy)

    private fun action(block: suspend () -> Unit) {
        work.run(block = block)
    }

    val member = MemberActions(profiles, uid, ::action) { notice.value = it }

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

    /** An old error would close the picker as it opens. */
    fun loadFlashTexts() {
        error.value = null
        member.loadFlashTexts()
    }

    fun deleteComment(c: Comment) = action {
        profiles.deleteComment(c.id, uid)
        profile.update { it!!.copy(comments = it.comments - c) }
    }

    suspend fun shareLink() = profiles.shareLink()

    suspend fun videoUrl(photo: Photo) = profiles.videoUrl(photo)

    /** What Save downloads: the MP4, or the gallery's full-size photo, never the shown fallback. */
    suspend fun fullUrl(photo: Photo) = fullSizeUrl(photo.uid, photo.video, { profiles.videoUrl(photo) }, large.value) { profiles.largePhotos(uid).also { large.value = it } }

    fun loadLarge() {
        if (large.value == null) guarded(error) { large.value = profiles.largePhotos(uid) }
    }
}

private sealed interface Prompt {
    class Member(val ask: MemberAsk) : Prompt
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
    val p = LocalPalette.current
    var prompt by remember { mutableStateOf<Prompt?>(null) }
    var viewing by rememberSaveable { mutableStateOf<Int?>(null) }
    Column(Modifier.fillMaxSize().background(p.background)) {
        val pr = profile
        ProfileTopBar(vm, pr, onBack, onMessage, onShowOnMap) { prompt = it }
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
private fun ProfileTopBar(
    vm: ProfileViewModel, pr: Profile?, onBack: () -> Unit, onMessage: (String) -> Unit, onShowOnMap: (Double, Double) -> Unit, onPrompt: (Prompt) -> Unit,
) {
    val p = LocalPalette.current
    val context = LocalContext.current
    val busy by vm.busy.collectAsStateWithLifecycle()
    var menu by remember { mutableStateOf(false) }
    val sharing = rememberTask(single = true)
    fun share() = sharing.run {
        attempt({ vm.error.value = it }) {
            context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, vm.shareLink()), null))
        }
    }
    fun pick(action: () -> Unit) = closing({ menu = false }, action)
    TopBar(pr?.member?.name.orEmpty(), onBack, loading = busy) {
        if (pr == null) return@TopBar
        if (pr.self) IconAction(Icons.Rounded.Share, "Share", { share() }, enabled = !sharing.busy)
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
                        onPrompt(Prompt.Member(MemberAsk.Flash))
                    })
                    MenuItem("Show on map", null, pick { vm.member.showOnMap(onShowOnMap) })
                    MenuItem("Block", null, pick { onPrompt(Prompt.Member(MemberAsk.Block)) }, destructive = true)
                    MenuItem("Report", null, pick { onPrompt(Prompt.Member(MemberAsk.Report)) })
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
                AsyncImage(peopleImage(photo?.url ?: pr.member.avatar), "Photo ${i + 1} of ${pr.photos.size}", Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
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
        val status = listOf(if (invisible) "Invisible" else seenLabel(m).ifEmpty { m.presence.label() }, m.city).filter { it.isNotEmpty() }
        Row(
            Modifier.clearAndSetSemantics { contentDescription = status.joinToString(", ") },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            StatusDot(m.presence)
            Spacer(Modifier.width(6.dp))
            Text(
                status.joinToString(" · "),
                style = MaterialTheme.typography.bodySmall, color = p.textSecondary,
            )
        }
        FlowRow(Modifier.padding(top = Space.xxs), horizontalArrangement = Arrangement.spacedBy(5.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            // Always there on someone else's profile: the distance, or that the member shares no position.
            if (!pr.self) Chip(distance ?: "Distance hidden", emphasis = distance != null)
            listOf(m.pumping, m.mobility, pr.serology).filter { it.isNotEmpty() }.forEach {
                Chip(it)
            }
        }
        if (m.presentation.isNotEmpty()) HashtagText(m.presentation, onHashtag, Modifier.padding(top = Space.xs), MaterialTheme.typography.bodyMedium)
    }
}

/** Opens at once on the thumbnails, each replaced by its full size once in: one window, no loading dialog before it. */
@Composable
private fun Viewer(vm: ProfileViewModel, pr: Profile, start: Int, mediaSources: (Boolean) -> MediaSource.Factory, onDismiss: () -> Unit) {
    val large by vm.large.collectAsStateWithLifecycle()
    val l = large
    MediaViewer(
        pr.photos.map { galleryPage(l, it.uid, it.url, it.video) }, start, mediaSources, onDismiss,
        resolveVideo = { vm.videoUrl(pr.photos[it]) }, saveUrl = { vm.fullUrl(pr.photos[it]) },
    )
}

@Composable
private fun ProfilePrompts(vm: ProfileViewModel, pr: Profile?, prompt: Prompt?, onBack: () -> Unit, onDone: () -> Unit) {
    when (prompt) {
        is Prompt.Member -> {
            val error by vm.error.collectAsStateWithLifecycle()
            MemberPrompts(vm.member, pr?.member?.name.orEmpty(), prompt.ask, error, onDone, onBack)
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
    PersonRow(
        c.avatar, null, c.name, c.age, c.userUid, avatarSize = AvatarSize.sm,
        marks = { Text(c.ago, Modifier.padding(start = Space.sm), style = MaterialTheme.typography.labelSmall, color = p.textSecondary) },
        body = { Text(c.text, style = MaterialTheme.typography.bodyMedium) },
        trailing = { if (c.deletable) IconAction(Icons.Rounded.Delete, "Delete testimonial", onDelete, tint = p.textSecondary) },
    )
}
