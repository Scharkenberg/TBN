package tbn.feature.profile

import tbn.design.Space
import tbn.design.Radius
import tbn.design.TbnDialog
import tbn.design.TbnTextButton
import tbn.design.Progress
import kotlinx.coroutines.Dispatchers
import androidx.compose.runtime.LaunchedEffect
import tbn.design.ReportDialog
import androidx.media3.exoplayer.source.MediaSource
import tbn.design.MediaViewer
import tbn.design.MediaPage
import tbn.design.CompactMenu
import tbn.design.MenuItem
import tbn.design.Pill
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.Flag
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Place
import androidx.compose.material.icons.rounded.Share
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import tbn.core.friendly
import tbn.design.LocalBottomInset
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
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
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Verified
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import coil3.compose.AsyncImage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import tbn.core.Comment
import tbn.core.Profile
import tbn.core.Profiles
import tbn.design.Avatar
import tbn.design.CompactField
import tbn.design.HideNav
import tbn.design.IconAction
import tbn.design.LocalPalette
import tbn.design.NameAge
import tbn.design.SectionHeader
import tbn.design.StatusDot
import tbn.design.TopBar
import tbn.design.label

class ProfileViewModel(private val profiles: Profiles, private val uid: String) : ViewModel() {
    val profile = MutableStateFlow<Profile?>(null)
    val error = MutableStateFlow<String?>(null)
    val canComment = MutableStateFlow(false)

    init {
        guarded { profile.value = profiles.profile(uid) }
    }

    private fun guarded(block: suspend () -> Unit) = viewModelScope.launch(Dispatchers.Default) {
        try {
            block()
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            error.value = e.friendly()
        }
    }

    fun more() = guarded {
        val p = profile.value!!
        val (list, more) = profiles.moreComments(uid, p.comments.size)
        profile.update { it!!.copy(comments = it.comments + list, moreComments = more) }
    }

    fun toggleFavorite() = guarded {
        val on = profiles.toggleFavorite(uid)
        profile.update { it!!.copy(member = it.member.copy(favorite = on)) }
    }

    fun openComment() = guarded { canComment.value = profiles.canComment(uid) }

    fun comment(text: String) = guarded {
        profiles.comment(uid, text)
        profile.value = profiles.profile(uid)
    }

    val flashTexts = MutableStateFlow<List<Pair<String, String>>?>(null)
    val notice = MutableStateFlow<String?>(null)

    fun loadFlashTexts() = guarded { flashTexts.value = profiles.flashTexts(uid) }

    fun flash(textId: String) = guarded {
        profiles.flash(uid, textId)
        notice.value = "Flash sent"
    }

    fun block() = guarded {
        profiles.block(uid)
        notice.value = "Blocked"
    }

    fun report(type: String, message: String, mine: Boolean?) = guarded {
        profiles.report(uid, type, message, mine)
        notice.value = "Report sent"
    }

    fun deleteComment(c: Comment) = guarded {
        profiles.deleteComment(c.id, uid)
        profile.update { it!!.copy(comments = it.comments - c) }
        notice.value = "Testimonial deleted"
    }

    /** null: the member hides the position (or it is premium-only on the site). */
    suspend fun position() = profiles.position(uid)

    suspend fun shareLink() = profiles.shareLink()

    suspend fun videoUrl(photo: tbn.core.Photo) = profiles.videoUrl(photo)

    val large = MutableStateFlow<Map<String, String>>(emptyMap())

    fun loadLarge() {
        if (large.value.isEmpty()) guarded { large.value = profiles.largePhotos(uid) }
    }
}

private enum class Sheet { Flash, Block, Report, DeleteComment }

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
    val canComment by vm.canComment.collectAsStateWithLifecycle()
    val p = LocalPalette.current
    var writing by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var sheet by remember { mutableStateOf<Sheet?>(null) }
    var viewing by remember { mutableStateOf<Int?>(null) }
    val notice by vm.notice.collectAsStateWithLifecycle()
    var deleting by remember { mutableStateOf<Comment?>(null) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val context = androidx.compose.ui.platform.LocalContext.current
    fun showOnMap() = scope.launch {
        try {
            vm.position()?.let { (lat, lng) -> onShowOnMap(lat, lng) } ?: run { vm.notice.value = "This member does not show a position" }
        } catch (e: Exception) {
            vm.error.value = e.friendly()
        }
    }
    fun share() = scope.launch {
        try {
            val link = vm.shareLink()
            context.startActivity(android.content.Intent.createChooser(android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain").putExtra(android.content.Intent.EXTRA_TEXT, link), null))
        } catch (e: Exception) {
            vm.error.value = e.friendly()
        }
    }
    Column(Modifier.fillMaxSize().background(p.background)) {
        val pr = profile
        TopBar(pr?.member?.name.orEmpty(), onBack) {
            if (pr != null && pr.self) IconAction(Icons.Rounded.Share, "Share my profile", { share() })
            if (pr != null && !pr.self) {
                IconAction(if (pr.member.favorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder, if (pr.member.favorite) "Remove favourite" else "Add favourite", vm::toggleFavorite, tint = if (pr.member.favorite) p.accent else p.text)
                IconAction(Icons.AutoMirrored.Rounded.Chat, "Message", { onMessage(pr.member.uid) })
                Box {
                    IconAction(Icons.Rounded.MoreVert, "More", { menu = true })
                    CompactMenu(menu, { menu = false }) {
                        MenuItem("Send a flash", Icons.Rounded.Bolt, { menu = false; vm.loadFlashTexts(); sheet = Sheet.Flash })
                        MenuItem("Position on the map", Icons.Rounded.Place, { menu = false; showOnMap() })
                        MenuItem("Block", Icons.Rounded.Block, { menu = false; sheet = Sheet.Block })
                        MenuItem("Report", Icons.Rounded.Flag, { menu = false; sheet = Sheet.Report }, destructive = true)
                    }
                }
            }
        }
        error?.let { Text(it, Modifier.padding(Space.lg), color = p.error, style = MaterialTheme.typography.bodySmall) }
        notice?.let { Text(it, Modifier.padding(horizontal = Space.lg, vertical = Space.sm), color = p.online, style = MaterialTheme.typography.bodySmall) }
        if (pr == null) return@Column Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { if (error == null) Progress(Modifier.size(28.dp), strokeWidth = 2.5.dp) }
        val m = pr.member
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 16.dp + LocalBottomInset.current)) {
            item {
                val pager = rememberPagerState { pr.photos.size.coerceAtLeast(1) }
                Box(Modifier.fillMaxWidth().aspectRatio(1f).background(p.media)) {
                    HorizontalPager(pager, Modifier.fillMaxSize()) { i ->
                        val photo = pr.photos.getOrNull(i)
                        Box(Modifier.clickable { if (pr.photos.isNotEmpty()) viewing = i }) {
                            AsyncImage(photo?.url ?: m.avatar, "Photo ${i + 1} of ${pr.photos.size}", Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                            if (photo?.video == true) Icon(Icons.Rounded.PlayArrow, "Video", Modifier.align(Alignment.Center).size(44.dp).background(p.scrim, CircleShape).padding(Space.sm), tint = p.onMedia)
                        }
                    }
                    if (pr.photos.size > 1) Text(
                        "${pager.currentPage + 1}/${pr.photos.size}",
                        Modifier.align(Alignment.BottomEnd).padding(Space.md).background(p.scrim, RoundedCornerShape(Radius.sm)).padding(horizontal = Space.sm, vertical = 1.dp),
                        color = p.onMedia, style = MaterialTheme.typography.labelSmall,
                    )
                }
            }
            item {
                Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        NameAge(m.name, m.age, Modifier.weight(1f, false), MaterialTheme.typography.titleLarge)
                        if (m.certified) Icon(Icons.Rounded.Verified, "certified", Modifier.padding(start = Space.sm).size(18.dp), tint = p.online)
                    }
                    Row(Modifier.clearAndSetSemantics { contentDescription = (if (pr.self && m.presence == tbn.core.Presence.Offline) "invisible" else m.presence.label()) + ", " + m.lastSeen }, verticalAlignment = Alignment.CenterVertically) {
                        StatusDot(m.presence)
                        Spacer(Modifier.width(6.dp))
                        Text(
                            listOf(if (pr.self && m.presence == tbn.core.Presence.Offline) "Invisible" else m.lastSeen.ifEmpty { m.presence.label() }, m.city).filter { it.isNotEmpty() }.joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall, color = p.textSecondary,
                        )
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalArrangement = Arrangement.spacedBy(5.dp), modifier = Modifier.padding(top = Space.xxs)) {
                        listOf(m.pumping, m.mobility, pr.serology.substringAfter(": ")).filter { it.isNotEmpty() }.forEach {
                            Text(it, Modifier.background(p.surface3, RoundedCornerShape(Radius.sm)).padding(horizontal = 7.dp, vertical = 3.dp), style = MaterialTheme.typography.labelMedium)
                        }
                    }
                    if (m.presentation.isNotEmpty()) Text(m.presentation, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = Space.xs))
                }
            }
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SectionHeader("Testimonials", Modifier.weight(1f))
                    if (!pr.self) IconAction(Icons.Rounded.EditNote, "Write a testimonial", { vm.openComment(); writing = true }, tint = p.textSecondary)
                }
            }
            items(pr.comments, key = { it.id }) { c -> CommentRow(c) { deleting = c; sheet = Sheet.DeleteComment } }
            if (pr.moreComments) item {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) { IconAction(Icons.Rounded.ExpandMore, "More testimonials", vm::more, tint = p.textSecondary) }
            }
        }
    }
    val pr = profile
    viewing?.let { start ->
        val large by vm.large.collectAsStateWithLifecycle()
        LaunchedEffect(Unit) { vm.loadLarge() }
        if (pr != null) MediaViewer(pr.photos.map { MediaPage(large[it.uid] ?: it.url, it.video) }, start, mediaSources, { viewing = null }, resolveVideo = { vm.videoUrl(pr.photos[it]) })
    }
    when (sheet) {
        Sheet.Flash -> {
            val texts by vm.flashTexts.collectAsStateWithLifecycle()
            TbnDialog(
                onDismissRequest = { sheet = null },
                title = { Text("Send a flash", style = MaterialTheme.typography.titleMedium) },
                text = {
                    Column {
                        texts?.forEach { (id, label) -> MenuItem(label, Icons.Rounded.Bolt, { vm.flash(id); sheet = null }) }
                            ?: Progress(Modifier.size(24.dp), strokeWidth = 2.dp)
                    }
                },
                confirmButton = {}, dismissButton = { TbnTextButton({ sheet = null }) { Text("Cancel") } },
            )
        }
        Sheet.Block -> TbnDialog(
            onDismissRequest = { sheet = null },
            title = { Text("Block ${pr?.member?.name.orEmpty()}?", style = MaterialTheme.typography.titleMedium) },
            text = { Text("They can no longer see you or write to you. You can unblock them in Settings → Blocklist.", style = MaterialTheme.typography.bodyMedium) },
            confirmButton = { TbnTextButton({ vm.block(); sheet = null }) { Text("Block", color = p.error) } },
            dismissButton = { TbnTextButton({ sheet = null }) { Text("Cancel") } },
        )
        Sheet.Report -> ReportDialog({ sheet = null }) { type, message, mine -> vm.report(type, message, mine); sheet = null }
        Sheet.DeleteComment -> TbnDialog(
            onDismissRequest = { sheet = null },
            title = { Text("Delete this testimonial?", style = MaterialTheme.typography.titleMedium) },
            text = { Text("It is removed for good.", style = MaterialTheme.typography.bodyMedium) },
            confirmButton = { TbnTextButton({ deleting?.let(vm::deleteComment); sheet = null }) { Text("Delete", color = p.error) } },
            dismissButton = { TbnTextButton({ sheet = null }) { Text("Cancel") } },
        )
        null -> {}
    }
    if (writing) {
        var text by remember { mutableStateOf("") }
        TbnDialog(
            onDismissRequest = { writing = false },
            title = { Text("Testimonial", style = MaterialTheme.typography.titleMedium) },
            text = {
                if (canComment) CompactField(text, { text = it }, "Write something…", singleLine = false, maxLines = 6)
                else Text("You can write a testimonial after chatting with this member.", style = MaterialTheme.typography.bodyMedium)
            },
            confirmButton = { if (canComment) TbnTextButton({ vm.comment(text.trim()); writing = false }, enabled = text.isNotBlank()) { Text("Publish") } },
            dismissButton = { TbnTextButton({ writing = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun CommentRow(c: Comment, onDelete: () -> Unit) {
    val p = LocalPalette.current
    Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = if (c.deletable) Space.xxs else 14.dp, top = Space.sm, bottom = Space.sm)) {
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

