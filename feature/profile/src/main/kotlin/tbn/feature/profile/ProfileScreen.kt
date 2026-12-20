package tbn.feature.profile

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.draw.drawWithCache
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
import androidx.compose.ui.text.style.TextAlign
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
import tbn.core.favoriteChanged
import tbn.core.Photo
import tbn.core.Presence
import tbn.core.Profile
import tbn.core.Profiles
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
        // Toggled here or anywhere else (a card, a chat): the heart follows.
        viewModelScope.launch { favoriteChanged.collect { (who, on) -> if (who == uid) profile.update { it?.copy(member = it.member.copy(favorite = on)) } } }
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
        profiles.toggleFavorite(uid)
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
        profile.update { it!!.copy(comments = it.comments - c, commentCount = (it.commentCount - 1).coerceAtLeast(0)) }
    }

    suspend fun shareLink() = profiles.shareLink()

    suspend fun videoUrl(photo: Photo) = profiles.videoUrl(photo)

    /** What Save downloads: the MP4, or the gallery's full-size photo, never the shown fallback. */
    suspend fun fullUrl(photo: Photo) = fullSizeUrl(photo.uid, photo.video, { profiles.videoUrl(photo) }, large.value) { profiles.largePhotos(uid).also { large.value = it } }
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
                ProfileBody(vm, pr, distance, onHashtag, { viewing = it }) { prompt = it }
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
            TestimonialsHeader(pr.commentCount, if (pr.self) null else fun() {
                vm.openComment()
                onPrompt(Prompt.Write)
            })
        }
        if (pr.comments.isEmpty()) item {
            Text(
                if (pr.self) "No testimonials yet" else "No testimonials yet: be the first to write one",
                Modifier.padding(horizontal = Space.md).fillMaxWidth().layer(Level.Card).padding(Space.lg),
                style = MaterialTheme.typography.bodyMedium, color = p.textSecondary, textAlign = TextAlign.Center,
            )
        }
        items(pr.comments, key = { it.id }) { c ->
            TestimonialCard(c, Modifier.padding(horizontal = Space.md, vertical = Space.xs)) { onPrompt(Prompt.DeleteComment(c)) }
        }
        if (pr.moreComments) item {
            Box(Modifier.fillMaxWidth().padding(top = Space.sm), contentAlignment = Alignment.Center) {
                PillButton(Icons.Rounded.ExpandMore, "More testimonials", vm::more, filled = false, enabled = !busy)
            }
        }
    }
}

@Composable
private fun Photos(pr: Profile, onView: (Int) -> Unit) {
    val p = LocalPalette.current
    val pager = rememberPagerState { pr.photos.size.coerceAtLeast(1) }
    // The photos melt into the page at their foot (the counter stays clear): one gradient, built once per size.
    val fade = p.background
    Box(Modifier.fillMaxWidth().aspectRatio(1f).background(p.media)) {
        HorizontalPager(pager, Modifier.fillMaxSize().drawWithCache {
            val h = size.height * 0.22f
            val brush = Brush.verticalGradient(listOf(Color.Transparent, fade), startY = size.height - h, endY = size.height)
            onDrawWithContent {
                drawContent()
                drawRect(brush, topLeft = Offset(0f, size.height - h))
            }
        }) { i ->
            val photo = pr.photos.getOrNull(i)
            Box(Modifier.clickable(enabled = photo != null) { onView(i) }) {
                // The whole medium copy, not the square thumbnail: the viewer opens on this same copy, already in memory.
                AsyncImage(peopleImage(photoFile(photo?.url ?: pr.member.avatar, "medium")), "Photo ${i + 1} of ${pr.photos.size}", Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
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

/** Opens at once, each photo whole from the first frame it shows: one window, no loading dialog before it. */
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

/** The section's heading: a quote mark in the accent, the title, how many there are, and Write on someone else's profile. */
@Composable
private fun TestimonialsHeader(count: Int, onWrite: (() -> Unit)?) {
    val p = LocalPalette.current
    Row(Modifier.fillMaxWidth().padding(start = Space.md, end = Space.md, top = Space.xl, bottom = Space.sm), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(32.dp).background(p.accentSoft, CircleShape), contentAlignment = Alignment.Center) {
            Icon(Icons.Rounded.FormatQuote, null, Modifier.size(IconSize.sm), tint = p.accent)
        }
        Text("Testimonials", Modifier.padding(start = Space.sm), style = MaterialTheme.typography.titleMedium)
        if (count > 0) Chip("$count", Modifier.padding(start = Space.sm), compact = true)
        Spacer(Modifier.weight(1f))
        if (onWrite != null) PillButton(Icons.Rounded.EditNote, "Write", onWrite, filled = false, description = "Write a testimonial", height = 34.dp)
    }
}

/** One testimonial as a card: who wrote it and when, then the words behind an accent bar, as a quote. */
@Composable
private fun TestimonialCard(c: Comment, modifier: Modifier, onDelete: () -> Unit) {
    val p = LocalPalette.current
    Column(modifier.fillMaxWidth().layer(Level.Card).padding(Space.md), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Avatar(c.avatar, null, AvatarSize.sm, uid = c.userUid)
            Column(Modifier.weight(1f).padding(start = Space.sm)) {
                NameAge(c.name, c.age, uid = c.userUid)
                Text(c.ago, style = MaterialTheme.typography.labelSmall, color = p.textSecondary)
            }
            if (c.rating > 0) Row(Modifier.padding(start = Space.sm).clearAndSetSemantics { contentDescription = "${c.rating} of 5" }) {
                repeat(5) { i -> Icon(Icons.Rounded.Star, null, Modifier.size(14.dp), tint = if (i < c.rating) p.recent else p.border) }
            }
            if (c.deletable) IconAction(Icons.Rounded.Delete, "Delete testimonial", onDelete, tint = p.textSecondary)
        }
        Row(Modifier.height(IntrinsicSize.Min)) {
            Box(Modifier.width(3.dp).fillMaxHeight().background(p.accent.copy(alpha = 0.5f), CircleShape))
            Text(c.text, Modifier.padding(start = Space.sm), style = MaterialTheme.typography.bodyMedium)
        }
    }
}
