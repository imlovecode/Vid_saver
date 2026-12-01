package com.example.videosaver

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val shared = if (intent?.action == "android.intent.action.SEND") intent.getStringExtra("android.intent.extra.TEXT") else null
        setContent {
            MaterialTheme(colorScheme = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()) {
                Surface(Modifier.fillMaxSize()) { Screen(shared) }
            }
        }
    }
}

private fun fmtDur(s: Int) = if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s % 3600 / 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
private fun fmtSize(b: Long?) = if (b == null) "" else " · ~%.1f MB".format(b / 1048576.0)

@Composable
fun Screen(shared: String?, vm: MainViewModel = viewModel()) {
    val s by vm.state.collectAsState()
    val clip = LocalClipboardManager.current

    LaunchedEffect(s.ready) {
        if (s.ready && s.url.isEmpty()) {
            val t = shared ?: clip.getText()?.text
            if (t != null && t.trim().startsWith("http")) { vm.setUrl(t.trim()); vm.fetchInfo() }
        }
    }

    Column(
        Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text("Video Saver", style = MaterialTheme.typography.headlineMedium)
        Text("YouTube · Instagram Reels · Facebook — পাবলিক ভিডিও", style = MaterialTheme.typography.bodySmall)

        OutlinedTextField(
            value = s.url, onValueChange = vm::setUrl, modifier = Modifier.fillMaxWidth(),
            label = { Text("ভিডিও লিংক") }, singleLine = true
        )
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedButton(onClick = {
                clip.getText()?.text?.let { vm.setUrl(it); vm.fetchInfo() }
            }, enabled = s.ready && !s.loading) { Text("পেস্ট") }
            Button(onClick = vm::fetchInfo, enabled = s.ready && !s.loading && s.url.isNotEmpty(), modifier = Modifier.weight(1f)) {
                Text(if (!s.ready) "ইঞ্জিন চালু হচ্ছে…" else if (s.loading) "খোঁজা হচ্ছে…" else "ভিডিও খুঁজুন")
            }
        }
        if (s.loading) LinearProgressIndicator(Modifier.fillMaxWidth())

        if (s.title != null) {
            Card(Modifier.fillMaxWidth()) {
                Column {
                    AsyncImage(
                        model = s.thumb, contentDescription = null, contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxWidth().height(190.dp).clip(RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp))
                    )
                    Column(Modifier.padding(14.dp)) {
                        Text(s.title!!, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                        Text("সময়: ${fmtDur(s.duration)}", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }

            Text("ফরম্যাট", style = MaterialTheme.typography.titleSmall)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                itemsIndexed(FORMATS) { _, f ->
                    FilterChip(selected = s.format == f, onClick = { vm.selectFormat(f) }, label = { Text(f) })
                }
            }

            val audioOnly = s.format == "MP3" || s.format == "M4A"
            if (!audioOnly) {
                Text("রেজোলিউশন ও সাইজ", style = MaterialTheme.typography.titleSmall)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    itemsIndexed(s.qualities) { i, q ->
                        FilterChip(selected = s.selected == i, onClick = { vm.selectQuality(i) }, label = { Text(q.label + fmtSize(q.sizeBytes)) })
                    }
                }
            }

            if (s.downloading) {
                LinearProgressIndicator(progress = { s.progress }, modifier = Modifier.fillMaxWidth())
                OutlinedButton(onClick = vm::cancel, modifier = Modifier.fillMaxWidth()) { Text("বাতিল") }
            } else {
                Button(onClick = vm::download, modifier = Modifier.fillMaxWidth().height(56.dp)) { Text("ডাউনলোড") }
            }
        }

        if (s.status.isNotEmpty()) Text(s.status, color = MaterialTheme.colorScheme.primary)
        s.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    }
}
