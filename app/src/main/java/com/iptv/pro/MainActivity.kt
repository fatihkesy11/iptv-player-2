package com.iptv.pro

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.URL

// Kanal veri modeli
data class Channel(val name: String, val url: String)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                IptvAppScreen()
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun IptvAppScreen() {
    val context = LocalContext.current
    var playlistUrl by remember { mutableStateOf("") }
    var channels by remember { mutableStateOf(listOf<Channel>()) }
    var isLoading by remember { mutableStateOf(false) }
    var selectedChannel by remember { mutableStateOf<Channel?>(null) }
    val coroutineScope = rememberCoroutineScope()

    // Media3 ExoPlayer kurulumu
    val exoPlayer = remember {
        ExoPlayer.Builder(context).build().apply {
            playWhenReady = true
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            exoPlayer.release()
        }
    }

    Column(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        // Üst Kısım: M3U Link Girişi
        Surface(modifier = Modifier.fillMaxWidth().padding(16.dp), color = MaterialTheme.colorScheme.surface) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = playlistUrl,
                    onValueChange = { playlistUrl = it },
                    label = { Text("IPTV M3U Linki") },
                    modifier = Modifier.weight(1f).padding(end = 8.dp)
                )
                Button(onClick = {
                    if (playlistUrl.isNotEmpty()) {
                        isLoading = true
                        coroutineScope.launch {
                            try {
                                val parsedChannels = withContext(Dispatchers.IO) {
                                    parseM3uPlaylist(playlistUrl)
                                }
                                channels = parsedChannels
                            } catch (e: Exception) {
                                channels = emptyList()
                            } finally {
                                isLoading = false
                            }
                        }
                    }
                }) {
                    Text("Yükle")
                }
            }
        }

        // Alt Kısım: Kanal Listesi ve Video Player
        Row(modifier = Modifier.fillMaxSize()) {
            // Sol Taraf: Kanal Listesi
            Column(modifier = Modifier.width(200.dp).fillMaxHeight().background(Color.DarkGray)) {
                if (isLoading) {
                    CircularProgressIndicator(modifier = Modifier.padding(16.dp))
                } else {
                    LazyColumn(modifier = Modifier.fillMaxSize()) {
                        items(channels) { channel ->
                            ListItem(
                                headlineContent = { Text(channel.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                modifier = Modifier.clickable {
                                    selectedChannel = channel
                                    exoPlayer.setMediaItem(MediaItem.fromUri(channel.url))
                                    exoPlayer.prepare()
                                    exoPlayer.play()
                                }
                            )
                            HorizontalDivider(color = Color.Gray)
                        }
                    }
                }
            }

            // Sağ Taraf: Video Player
            Box(modifier = Modifier.fillMaxSize()) {
                if (selectedChannel != null) {
                    AndroidView(
                        modifier = Modifier.fillMaxSize(),
                        factory = {
                            PlayerView(context).apply {
                                player = exoPlayer
                                useController = true
                            }
                        }
                    )
                } else {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text("Lütfen bir kanal seçin", color = Color.White)
                    }
                }
            }
        }
    }
}

// Arka planda M3U dosyasını okuyup parse eden fonksiyon
fun parseM3uPlaylist(url: String): List<Channel> {
    val channels = mutableListOf<Channel>()
    val lines = URL(url).readText().split("\n")
    var currentName = "Kanal"
    
    for (line in lines) {
        if (line.startsWith("#EXTINF:")) {
            // Kanal adını çek (virgülden sonrasını al)
            val parts = line.split(",")
            if (parts.size > 1) {
                currentName = parts.last().trim()
            }
        } else if (line.trim().isNotEmpty() && !line.startsWith("#")) {
            channels.add(Channel(currentName, line.trim()))
        }
    }
    return channels
}
