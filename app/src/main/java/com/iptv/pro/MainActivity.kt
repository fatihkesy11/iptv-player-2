package com.iptv.pro

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
            MaterialTheme(
                colorScheme = darkColorScheme() // Karanlık tema
            ) {
                IptvAppScreen()
            }
        }
    }
}

@Composable
fun IptvAppScreen() {
    val context = LocalContext.current
    var playlistUrl by remember { mutableStateOf("") }
    var channels by remember { mutableStateOf(listOf<Channel>()) }
    var isLoading by remember { mutableStateOf(false) }
    var selectedChannel by remember { mutableStateOf<Channel?>(null) }
    var showChannelList by remember { mutableStateOf(true) }
    var showUrlDialog by remember { mutableStateOf(false) }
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

    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        // Tam Ekran Video Player
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = {
                PlayerView(context).apply {
                    player = exoPlayer
                    useController = true
                    setShutterBackgroundColor(android.graphics.Color.BLACK)
                }
            }
        )

        // Sol Üstte Kanal Listesi Butonu
        IconButton(
            onClick = { showChannelList = !showChannelList },
            modifier = Modifier.align(Alignment.TopStart).padding(16.dp)
        ) {
            Icon(Icons.Default.List, contentDescription = "Kanal Listesi", tint = Color.White)
        }

        // Ayarlar Butonu (M3U Link Girişi)
        IconButton(
            onClick = { showUrlDialog = true },
            modifier = Modifier.align(Alignment.TopEnd).padding(16.dp)
        ) {
            Icon(Icons.Default.Settings, contentDescription = "Ayarlar", tint = Color.White)
        }

        // Kanal Listesi Overlay
        if (showChannelList) {
            Surface(
                modifier = Modifier.fillMaxHeight().width(300.dp).padding(16.dp),
                color = Color.Black.copy(alpha = 0.8f),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column {
                    Text(
                        text = "KANALLAR",
                        color = Color.White,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(16.dp)
                    )
                    if (channels.isEmpty()) {
                        Text(
                            text = if (isLoading) "Yükleniyor..." else "Kanal yok. Sağ üstten M3U ekleyin.",
                            color = Color.Gray,
                            modifier = Modifier.padding(16.dp)
                        )
                    } else {
                        LazyColumn {
                            items(channels) { channel ->
                                ChannelItem(channel, selectedChannel) {
                                    selectedChannel = channel
                                    exoPlayer.setMediaItem(MediaItem.fromUri(channel.url))
                                    exoPlayer.prepare()
                                    exoPlayer.play()
                                    showChannelList = false // Kanal seçilince listeyi kapat
                                }
                            }
                        }
                    }
                }
            }
        }

        // M3U Link Giriş Dialog'u
        if (showUrlDialog) {
            AlertDialog(
                onDismissRequest = { showUrlDialog = false },
                title = { Text("M3U Playlist Ekle") },
                text = {
                    OutlinedTextField(
                        value = playlistUrl,
                        onValueChange = { playlistUrl = it },
                        label = { Text("Playlist URL") }
                    )
                },
                confirmButton = {
                    Button(onClick = {
                        showUrlDialog = false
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
                },
                dismissButton = {
                    TextButton(onClick = { showUrlDialog = false }) {
                        Text("İptal")
                    }
                }
            )
        }
    }
}

// Kanal listesi öğesi (TV kumandası için odaklanabilir)
@Composable
fun ChannelItem(channel: Channel, selectedChannel: Channel?, onClick: () -> Unit) {
    val isSelected = selectedChannel == channel
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(if (isSelected) Color(0xFF1DB954) else Color.Transparent)
            .clickable { onClick() }
            .focusable()
            .padding(12.dp)
    ) {
        Text(
            text = channel.name,
            color = if (isSelected) Color.Black else Color.White,
            fontSize = 16.sp
        )
    }
}

// Arka planda M3U dosyasını okuyup parse eden fonksiyon
fun parseM3uPlaylist(url: String): List<Channel> {
    val channels = mutableListOf<Channel>()
    val lines = URL(url).readText().split("\n")
    var currentName = "Kanal"
    
    for (line in lines) {
        if (line.startsWith("#EXTINF:")) {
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
