package tbn.feature.profile

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextOverflow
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
import tbn.design.Level
import tbn.design.LocalPalette
import tbn.design.StatusDot
import tbn.design.label
import tbn.design.layer

class ProfileViewModel(private val profiles: Profiles, private val uid: String) : ViewModel() {
    val profile = MutableStateFlow<Profile?>(null)
    val error = MutableStateFlow<String?>(null)
    val canComment = MutableStateFlow(false)

    init {
        guarded { profile.value = profiles.profile(uid) }
    }

    private fun guarded(block: suspend () -> Unit) = viewModelScope.launch {
        try {
            block()
        } catch (e: Exception) {
            error.value = e.toString()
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
}

@Composable
fun ProfileScreen(profiles: Profiles, uid: String, onBack: () -> Unit, onMessage: (String) -> Unit) {
    BackHandler(onBack = onBack)
    val vm = viewModel(key = "profile$uid") { ProfileViewModel(profiles, uid) }
    val profile by vm.profile.collectAsStateWithLifecycle()
    val error by vm.error.collectAsStateWithLifecycle()
    val canComment by vm.canComment.collectAsStateWithLifecycle()
    val p = LocalPalette.current
    var writing by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().background(p.background)) {
        Row(Modifier.fillMaxWidth().layer(Level.Raised, RectangleShape, border = false).height(56.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
            Text(profile?.member?.name.orEmpty(), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        error?.let { Text(it, Modifier.padding(12.dp), color = p.error) }
        val pr = profile ?: return@Column Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { if (error == null) CircularProgressIndicator() }
        val m = pr.member
        LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                val pager = rememberPagerState { pr.photos.size.coerceAtLeast(1) }
                Box(Modifier.fillMaxWidth().aspectRatio(1f).background(p.media)) {
                    HorizontalPager(pager, Modifier.fillMaxSize()) { i ->
                        val photo = pr.photos.getOrNull(i)
                        Box {
                            AsyncImage(photo?.url ?: m.avatar, "Photo ${i + 1} of ${pr.photos.size}", Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                            if (photo?.video == true) Icon(
                                Icons.Filled.PlayArrow, "Video", Modifier.align(Alignment.Center).size(56.dp).background(p.scrim, MaterialTheme.shapes.extraLarge).padding(8.dp),
                                tint = p.onMedia,
                            )
                        }
                    }
                    if (pr.photos.size > 1) Text(
                        "${pager.currentPage + 1}/${pr.photos.size}",
                        Modifier.align(Alignment.BottomEnd).padding(8.dp).background(p.scrim, MaterialTheme.shapes.small).padding(horizontal = 6.dp, vertical = 2.dp),
                        color = p.onMedia, style = MaterialTheme.typography.labelSmall,
                    )
                }
            }
            item {
                Column(Modifier.padding(horizontal = 12.dp).fillMaxWidth().layer(Level.Card).padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("${m.name}  ${m.age}", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                        if (m.certified) Text("✔ certified", style = MaterialTheme.typography.labelMedium, color = p.online)
                    }
                    Row(Modifier.clearAndSetSemantics { contentDescription = m.presence.label() + ", " + m.lastSeen }, verticalAlignment = Alignment.CenterVertically) {
                        StatusDot(m.presence)
                        Spacer(Modifier.width(6.dp))
                        Text(m.lastSeen.ifEmpty { m.presence.label() }, style = MaterialTheme.typography.bodySmall, color = p.textSecondary)
                    }
                    if (m.city.isNotEmpty()) Text(m.city, style = MaterialTheme.typography.bodyMedium, color = p.textSecondary)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(m.pumping, m.mobility, pr.serology).filter { it.isNotEmpty() }.forEach {
                            Text(it, Modifier.layer(Level.Card, MaterialTheme.shapes.small).padding(horizontal = 8.dp, vertical = 4.dp), style = MaterialTheme.typography.labelMedium)
                        }
                    }
                    if (m.presentation.isNotEmpty()) Text(m.presentation, style = MaterialTheme.typography.bodyMedium)
                    if (!pr.self) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilledTonalButton({ onMessage(m.uid) }) {
                            Icon(Icons.Filled.Email, null)
                            Text("  Message")
                        }
                        FilledTonalButton(vm::toggleFavorite) {
                            Icon(if (m.favorite) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder, null, tint = p.accent)
                            Text(if (m.favorite) "  Favourite" else "  Add favourite")
                        }
                    }
                }
            }
            item {
                Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Testimonials", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    if (!pr.self) TextButton({ vm.openComment(); writing = true }) { Text("Write") }
                }
            }
            items(pr.comments, key = { it.id }) { CommentRow(it) }
            if (pr.moreComments) item { TextButton(vm::more, Modifier.padding(horizontal = 12.dp)) { Text("More testimonials") } }
            item { Spacer(Modifier.height(16.dp)) }
        }
    }
    if (writing) {
        var text by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { writing = false },
            title = { Text("Testimonial") },
            text = {
                if (canComment) OutlinedTextField(text, { text = it }, minLines = 3, shape = MaterialTheme.shapes.large)
                else Text("You can write a testimonial after chatting with this member.")
            },
            confirmButton = {
                if (canComment) TextButton({ vm.comment(text.trim()); writing = false }, enabled = text.isNotBlank()) { Text("Publish") }
            },
            dismissButton = { TextButton({ writing = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun CommentRow(c: Comment) {
    val p = LocalPalette.current
    Row(Modifier.padding(horizontal = 12.dp).fillMaxWidth().layer(Level.Card).padding(10.dp)) {
        Avatar(c.avatar, null, 40.dp)
        Column(Modifier.padding(start = 10.dp)) {
            Row {
                Text("${c.name} ${c.age}", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                Text(c.ago, style = MaterialTheme.typography.labelSmall, color = p.textSecondary)
            }
            Text(c.text, style = MaterialTheme.typography.bodyMedium)
        }
    }
}
