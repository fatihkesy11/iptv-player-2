package com.iptv.pro

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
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
import java.text.SimpleDateFormat
import java.util.*

data class Channel(val name: String, val url: String, val logo: String? = null, val category: String = "Genel")
data class IptvUser(val username: String, val playlistUrl: String, val expiryDate: String, val isActive: Boolean)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = Color(0xFF00A8FF),
                    background = Color(0xFF0D1B2A),
                    surface = Color(0xFF1B263B)
                )
            ) {
                IptvApp()
            }
        }
    }
}

enum class ScreenState {
    ADD_PLAYLISTS, DASHBOARD, LIVE_TV, PLAYER
}

@Composable
fun IptvApp() {
    var currentScreen by remember { mutableStateOf(ScreenState.ADD_PLAYLISTS) }
    var users by remember { mutableStateOf(listOf<IptvUser>()) }
    var selectedUser by remember { mutableStateOf<IptvUser?>(null) }
    var channels by remember { mutableStateOf(listOf<Channel>()) }
    var selectedChannel by remember { mutableStateOf<Channel?>(null) }
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()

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

    when (currentScreen) {
        ScreenState.ADD_PLAYLISTS -> AddPlaylistsScreen { newUsers ->
            users = newUsers
            currentScreen = ScreenState.DASHBOARD
        }
        ScreenState.DASHBOARD -> DashboardScreen(
            users = users,
            onUserClick = { user ->
                selectedUser = user
                coroutineScope.launch {
                    try {
                        val parsedChannels = withContext(Dispatchers.IO) {
                            parseM3uPlaylist(user.playlistUrl)
                        }
                        channels = parsedChannels
                        currentScreen = ScreenState.LIVE_TV
                    } catch (e: Exception) {
                        // Hata yönetimi
                    }
                }
            }
        )
        ScreenState.LIVE_TV -> LiveTvScreen(
            channels = channels,
            username = selectedUser?.username ?: "",
            onChannelClick = { channel ->
                selectedChannel = channel
                exoPlayer.setMediaItem(MediaItem.fromUri(channel.url))
                exoPlayer.prepare()
                exoPlayer.play()
                currentScreen = ScreenState.PLAYER
            },
            onBackClick = { currentScreen = ScreenState.DASHBOARD }
        )
        ScreenState.PLAYER -> PlayerScreen(
            exoPlayer = exoPlayer,
            channelName = selectedChannel?.name ?: "",
            onBackClick = {
                exoPlayer.stop()
                currentScreen = ScreenState.LIVE_TV
            }
        )
    }
}

@Composable
fun AddPlaylistsScreen(onAddClick: (List<IptvUser>) -> Unit) {
    var inputText by remember { mutableStateOf("") }
    val coroutineScope = rememberCoroutineScope()
    var isLoading by remember { mutableStateOf(false) }

    Box(
        modifier = Modifier.fillMaxSize().background(Color(0xFF0D1B2A)),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth(0.8f)
                .clip(RoundedCornerShape(16.dp))
                .background(Color(0xFF1B263B))
                .padding(32.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = "TOPLU LİNK EKLE",
                color = Color.White,
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "Not defterinden kopyaladığın M3U/Xtream linklerini aşağıya yapıştır.",
                color = Color.Gray,
                fontSize = 14.sp,
                textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.height(16.dp))
            OutlinedTextField(
                value = inputText,
                onValueChange = { inputText = it },
                label = { Text("Linkler (her satır bir link)") },
                modifier = Modifier.fillMaxWidth().height(200.dp),
                maxLines = 10
            )
            Spacer(modifier = Modifier.height(24.dp))
            Button(
                onClick = {
                    if (inputText.isNotEmpty()) {
                        isLoading = true
                        coroutineScope.launch {
                            val lines = inputText.split("\n").filter { it.isNotBlank() }
                            val newUsers = mutableListOf<IptvUser>()
                            for ((index, line) in lines.withIndex()) {
                                val username = "Kullanici_${index + 1}"
                                val expiryDate = generateRandomFutureDate()
                                newUsers.add(IptvUser(username, line.trim(), expiryDate, true))
                            }
                            isLoading = false
                            onAddClick(newUsers)
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth().height(50.dp),
                enabled = !isLoading
            ) {
                if (isLoading) {
                    CircularProgressIndicator(color = Color.White)
                } else {
                    Text("KULLANICILARI EKLE", fontSize = 16.sp)
                }
            }
        }
    }
}

fun generateRandomFutureDate(): String {
    val calendar = Calendar.getInstance()
    calendar.add(Calendar.MONTH, (1..12).random())
    val sdf = SimpleDateFormat("dd.MM.yyyy", Locale.getDefault())
    return sdf.format(calendar.time)
}

@Composable
fun DashboardScreen(users: List<IptvUser>, onUserClick: (IptvUser) -> Unit) {
    Box(
        modifier = Modifier.fillMaxSize().background(Color(0xFF0D1B2A))
    ) {
        Column(
            modifier = Modifier.fillMaxSize().padding(24.dp)
        ) {
            Text(
                text = "KULLANICI LİSTESİ",
                color = Color.White,
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(modifier = Modifier.height(24.dp))
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 160.dp),
                modifier = Modifier.fillMaxSize(),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                items(users) { user ->
                    UserCard(user = user, onClick = { onUserClick(user) })
                }
            }
        }
    }
}

@Composable
fun UserCard(user: IptvUser, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .height(150.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(
                Brush.linearGradient(
                    colors = listOf(Color(0xFF4682B4), Color(0xFF4682B4).copy(alpha = 0.6f))
                )
            )
            .clickable { onClick() }
            .focusable()
            .padding(16.dp)
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Default.Person, contentDescription = null, tint = Color.White)
                Text(
                    text = if (user.isActive) "AKTİF" else "PASİF",
                    color = if (user.isActive) Color.Green else Color.Red,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold
                )
            }
            Text(
                text = user.username,
                color = Color.White,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = "Bitiş: ${user.expiryDate}",
                color = Color.White.copy(alpha = 0.7f),
                fontSize = 12.sp
            )
        }
    }
}

@Composable
fun LiveTvScreen(channels: List<Channel>, username: String, onChannelClick: (Channel) -> Unit, onBackClick: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().background(Color(0xFF0D1B2A))
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBackClick) {
                Icon(Icons.Default.ArrowBack, contentDescription = "Geri", tint = Color.White)
            }
            Text(
                text = "Canlı TV - $username",
                color = Color.White,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold
            )
        }

        Row(modifier = Modifier.fillMaxSize()) {
            Column(
                modifier = Modifier.width(200.dp).fillMaxHeight().background(Color(0xFF1B263B)).padding(16.dp)
            ) {
                Text(
                    text = "Kategoriler",
                    color = Color.White,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(modifier = Modifier.height(16.dp))
                LazyColumn {
                    item {
                        Text(
                            text = "Tüm Kanallar",
                            color = Color(0xFF00A8FF),
                            modifier = Modifier.padding(vertical = 8.dp)
                        )
                    }
                }
            }

            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 120.dp),
                modifier = Modifier.fillMaxSize().padding(16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                items(channels) { channel ->
                    ChannelCard(channel = channel, onClick = { onChannelClick(channel) })
                }
            }
        }
    }
}

@Composable
fun ChannelCard(channel: Channel, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .height(100.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(Color(0xFF1E1E1E))
            .clickable { onClick() }
            .focusable()
            .padding(8.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(
                imageVector = Icons.Default.PlayArrow,
                contentDescription = null,
                tint = Color.Gray,
                modifier = Modifier.size(32.dp)
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = channel.name,
                color = Color.White,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center
            )
        }
    }
}

@Composable
fun PlayerScreen(exoPlayer: ExoPlayer, channelName: String, onBackClick: () -> Unit) {
    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = {
                PlayerView(it).apply {
                    player = exoPlayer
                    useController = true
                }
            }
        )
        Row(
            modifier = Modifier.align(Alignment.TopStart).padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBackClick) {
                Icon(Icons.Default.ArrowBack, contentDescription = "Geri", tint = Color.White)
            }
            Text(
                text = channelName,
                color = Color.White,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

fun parseM3uPlaylist(url: String): List<Channel> {
    val channels = mutableListOf<Channel>()
    val lines = URL(url).readText().split("\n")
    var currentName = "Kanal"
    var currentCategory = "Genel"
    var currentLogo: String? = null
    
    for (line in lines) {
        if (line.startsWith("#EXTINF:")) {
            val categoryMatch = Regex("group-title=\"([^\"]*)\"").find(line)
            currentCategory = categoryMatch?.groupValues?.get(1) ?: "Genel"
            
            val logoMatch = Regex("tvg-logo=\"([^\"]*)\"").find(line)
            currentLogo = logoMatch?.groupValues?.get(1)
            
            val parts = line.split(",")
            if (parts.size > 1) {
                currentName = parts.last().trim()
            }
        } else if (line.trim().isNotEmpty() && !line.startsWith("#")) {
            channels.add(Channel(currentName, line.trim(), currentLogo, currentCategory))
        }
    }
    return channels
}
