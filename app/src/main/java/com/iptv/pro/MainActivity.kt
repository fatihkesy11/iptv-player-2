package com.iptv.pro

import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import coil.request.ImageRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.*

// ================= MODELLER =================
enum class ContentType { LIVE, MOVIE, SERIES }

data class Channel(
    val name: String,
    val url: String,
    val logo: String? = null,
    val category: String = "Genel",
    val type: ContentType = ContentType.LIVE
)

data class IptvUser(
    val id: String,
    val username: String,
    val playlistUrl: String,
    val expiryDate: String,
    val isActive: Boolean
)

data class SeriesInfo(val title: String, val season: Int, val episodeLabel: String)

// ================= KALICI DEPOLAMA =================
object UserStorage {
    private const val PREFS_NAME = "iptv_pro_prefs"
    private const val KEY_USERS = "users"

    fun save(context: Context, users: List<IptvUser>) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val jsonArray = JSONArray()
        users.forEach { user ->
            val obj = JSONObject()
            obj.put("id", user.id)
            obj.put("username", user.username)
            obj.put("playlistUrl", user.playlistUrl)
            obj.put("expiryDate", user.expiryDate)
            obj.put("isActive", user.isActive)
            jsonArray.put(obj)
        }
        prefs.edit().putString(KEY_USERS, jsonArray.toString()).apply()
    }

    fun load(context: Context): List<IptvUser> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val jsonStr = prefs.getString(KEY_USERS, null) ?: return emptyList()
        return try {
            val jsonArray = JSONArray(jsonStr)
            val users = mutableListOf<IptvUser>()
            for (i in 0 until jsonArray.length()) {
                val obj = jsonArray.getJSONObject(i)
                users.add(
                    IptvUser(
                        id = obj.optString("id"),
                        username = obj.optString("username"),
                        playlistUrl = obj.optString("playlistUrl"),
                        expiryDate = obj.optString("expiryDate"),
                        isActive = obj.optBoolean("isActive", true)
                    )
                )
            }
            users
        } catch (e: Exception) {
            emptyList()
        }
    }
}

// ================= ANA ACTIVITY =================
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = Color(0xFF00A8FF),
                    background = Color(0xFF0D1B2A),
                    surface = Color(0xFF1B263B),
                    surfaceVariant = Color(0xFF24344D)
                )
            ) {
                IptvApp()
            }
        }
    }
}

// ================= EKRANLAR =================
enum class ScreenState {
    HOME, USERS, ADD_PLAYLISTS, TESTING, CONTENT, PLAYER, SETTINGS
}

@Composable
fun IptvApp() {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()

    var currentScreen by remember { mutableStateOf(ScreenState.HOME) }
    var users by remember { mutableStateOf(UserStorage.load(context)) }
    var selectedUser by remember { mutableStateOf<IptvUser?>(null) }
    var currentContentType by remember { mutableStateOf(ContentType.LIVE) }
    var channels by remember { mutableStateOf(listOf<Channel>()) }
    var isLoadingChannels by remember { mutableStateOf(false) }
    var selectedCategory by remember { mutableStateOf("Tümü") }
    var selectedChannel by remember { mutableStateOf<Channel?>(null) }

    // Diziler için navigasyon
    var selectedSeriesTitle by remember { mutableStateOf<String?>(null) }
    var selectedSeasonNumber by remember { mutableStateOf<Int?>(null) }

    // Saat
    var currentTime by remember { mutableStateOf(getCurrentDateTime()) }
    LaunchedEffect(Unit) {
        while (true) {
            currentTime = getCurrentDateTime()
            delay(30000)
        }
    }

    var testProgress by remember { mutableStateOf(0) }
    var totalLinks by remember { mutableStateOf(0) }
    var workingLinks by remember { mutableStateOf(0) }

    var isCheckingLinks by remember { mutableStateOf(false) }
    var checkProgress by remember { mutableStateOf(0) }
    var checkTotal by remember { mutableStateOf(0) }
    var removedCount by remember { mutableStateOf(0) }
    var showCheckResult by remember { mutableStateOf(false) }

    val exoPlayer = remember {
        ExoPlayer.Builder(context).build().apply { playWhenReady = true }
    }
    DisposableEffect(Unit) { onDispose { exoPlayer.release() } }

    val loadChannelsForUser: (IptvUser) -> Unit = { user ->
        isLoadingChannels = true
        channels = emptyList()
        selectedCategory = "Tümü"
        selectedSeriesTitle = null
        selectedSeasonNumber = null
        coroutineScope.launch {
            try {
                val chs = withContext(Dispatchers.IO) { parseM3uPlaylist(user.playlistUrl) }
                channels = chs
            } catch (e: Exception) {
                channels = emptyList()
            } finally {
                isLoadingChannels = false
            }
        }
    }

    val seriesData = remember(channels) {
        channels.filter { it.type == ContentType.SERIES }
            .groupBy { parseSeriesName(it.name).title }
    }

    when (currentScreen) {
        ScreenState.HOME -> HomeScreen(
            userCount = users.size,
            activeCount = users.count { it.isActive },
            currentTime = currentTime,
            onLiveTv = {
                currentContentType = ContentType.LIVE
                currentScreen = ScreenState.CONTENT
                val user = selectedUser ?: users.firstOrNull()
                selectedUser = user
                if (user != null) loadChannelsForUser(user)
            },
            onMovies = {
                currentContentType = ContentType.MOVIE
                currentScreen = ScreenState.CONTENT
                val user = selectedUser ?: users.firstOrNull()
                selectedUser = user
                if (user != null) loadChannelsForUser(user)
            },
            onSeries = {
                currentContentType = ContentType.SERIES
                currentScreen = ScreenState.CONTENT
                selectedSeriesTitle = null
                selectedSeasonNumber = null
                val user = selectedUser ?: users.firstOrNull()
                selectedUser = user
                if (user != null) loadChannelsForUser(user)
            },
            onUsers = { currentScreen = ScreenState.USERS },
            onSettings = { currentScreen = ScreenState.SETTINGS }
        )

        ScreenState.USERS -> UsersScreen(
            users = users,
            selectedUser = selectedUser,
            isCheckingLinks = isCheckingLinks,
            checkProgress = checkProgress,
            checkTotal = checkTotal,
            removedCount = removedCount,
            showCheckResult = showCheckResult,
            onUserSelect = { user ->
                selectedUser = user
                currentScreen = ScreenState.HOME
            },
            onUserDelete = { user ->
                val updated = users.filter { it.id != user.id }
                users = updated
                UserStorage.save(context, updated)
                if (selectedUser?.id == user.id) selectedUser = null
            },
            onAddClick = { currentScreen = ScreenState.ADD_PLAYLISTS },
            onCheckLinks = {
                isCheckingLinks = true
                checkProgress = 0
                checkTotal = users.size
                removedCount = 0
                coroutineScope.launch {
                    val validUsers = mutableListOf<IptvUser>()
                    var removed = 0
                    for ((index, user) in users.withIndex()) {
                        checkProgress = index + 1
                        val isValid = testPlaylistUrl(user.playlistUrl)
                        if (isValid) validUsers.add(user) else removed++
                    }
                    users = validUsers
                    UserStorage.save(context, validUsers)
                    removedCount = removed
                    isCheckingLinks = false
                    showCheckResult = true
                }
            },
            onDismissResult = { showCheckResult = false },
            onBack = { currentScreen = ScreenState.HOME }
        )

        ScreenState.ADD_PLAYLISTS -> AddPlaylistsScreen(
            onStartTest = { links ->
                totalLinks = links.size
                testProgress = 0
                workingLinks = 0
                currentScreen = ScreenState.TESTING
                coroutineScope.launch {
                    val validUsers = mutableListOf<IptvUser>()
                    for ((index, link) in links.withIndex()) {
                        testProgress = index + 1
                        val isValid = testPlaylistUrl(link)
                        if (isValid) {
                            val username = "Kullanici_${users.size + validUsers.size + 1}"
                            validUsers.add(
                                IptvUser(
                                    id = UUID.randomUUID().toString(),
                                    username = username,
                                    playlistUrl = link.trim(),
                                    expiryDate = generateRandomFutureDate(),
                                    isActive = true
                                )
                            )
                            workingLinks++
                        }
                    }
                    val updated = users + validUsers
                    users = updated
                    UserStorage.save(context, updated)
                    currentScreen = ScreenState.USERS
                }
            },
            onBack = { currentScreen = ScreenState.USERS }
        )

        ScreenState.TESTING -> TestingScreen(
            progress = testProgress,
            total = totalLinks,
            working = workingLinks
        )

        ScreenState.CONTENT -> {
            if (currentContentType == ContentType.SERIES) {
                SeriesBrowserScreen(
                    seriesData = seriesData,
                    selectedSeriesTitle = selectedSeriesTitle,
                    selectedSeasonNumber = selectedSeasonNumber,
                    isLoading = isLoadingChannels,
                    user = selectedUser,
                    onSeriesSelect = { title ->
                        selectedSeriesTitle = title
                        selectedSeasonNumber = null
                    },
                    onSeasonSelect = { season ->
                        selectedSeasonNumber = season
                    },
                    onEpisodeClick = { channel ->
                        selectedChannel = channel
                        exoPlayer.setMediaItem(MediaItem.fromUri(channel.url))
                        exoPlayer.prepare()
                        exoPlayer.play()
                        currentScreen = ScreenState.PLAYER
                    },
                    onBack = {
                        when {
                            selectedSeasonNumber != null -> selectedSeasonNumber = null
                            selectedSeriesTitle != null -> selectedSeriesTitle = null
                            else -> currentScreen = ScreenState.HOME
                        }
                    },
                    onChangeUser = { currentScreen = ScreenState.USERS }
                )
            } else {
                ContentScreen(
                    contentType = currentContentType,
                    user = selectedUser,
                    channels = channels,
                    isLoading = isLoadingChannels,
                    selectedCategory = selectedCategory,
                    onCategorySelect = { selectedCategory = it },
                    onItemClick = { channel ->
                        selectedChannel = channel
                        exoPlayer.setMediaItem(MediaItem.fromUri(channel.url))
                        exoPlayer.prepare()
                        exoPlayer.play()
                        currentScreen = ScreenState.PLAYER
                    },
                    onChangeUser = { currentScreen = ScreenState.USERS },
                    onBack = { currentScreen = ScreenState.HOME }
                )
            }
        }

        ScreenState.PLAYER -> PlayerScreen(
            exoPlayer = exoPlayer,
            channelName = selectedChannel?.name ?: "",
            onBackClick = {
                exoPlayer.stop()
                currentScreen = ScreenState.CONTENT
            }
        )

        ScreenState.SETTINGS -> SettingsScreen(
            onClearAll = {
                users = emptyList()
                selectedUser = null
                UserStorage.save(context, emptyList())
            },
            onBack = { currentScreen = ScreenState.HOME }
        )
    }
}

// ================= ANA SAYFA (Responsive + Saat) =================
@Composable
fun HomeScreen(
    userCount: Int,
    activeCount: Int,
    currentTime: String,
    onLiveTv: () -> Unit,
    onMovies: () -> Unit,
    onSeries: () -> Unit,
    onUsers: () -> Unit,
    onSettings: () -> Unit
) {
    BoxWithConstraints(
        modifier = Modifier.fillMaxSize().background(Color(0xFF0D1B2A)).padding(20.dp)
    ) {
        val isLandscape = maxWidth > maxHeight

        Column(modifier = Modifier.fillMaxSize()) {
            // Üst bar
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = "IPTV PRO",
                        color = Color.White,
                        fontSize = if (isLandscape) 26.sp else 22.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Aktif Kullanıcı: $activeCount / $userCount",
                        color = Color(0xFF00A8FF),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = currentTime,
                        color = Color.White,
                        fontSize = if (isLandscape) 18.sp else 14.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Hoş geldiniz",
                        color = Color.Gray,
                        fontSize = 11.sp
                    )
                }
            }

            Spacer(modifier = Modifier.height(if (isLandscape) 24.dp else 16.dp))

            val cards = listOf(
                Triple("CANLI TV", Icons.Default.PlayArrow, Color(0xFFE50914)),
                Triple("FİLMLER", Icons.Default.Star, Color(0xFFFF9800)),
                Triple("DİZİLER", Icons.Default.ThumbUp, Color(0xFF9C27B0)),
                Triple("KULLANICILAR", Icons.Default.Person, Color(0xFF2196F3)),
                Triple("AYARLAR", Icons.Default.Settings, Color(0xFF607D8B))
            )
            val actions = listOf(onLiveTv, onMovies, onSeries, onUsers, onSettings)
            val subtitles = listOf("Canlı Yayınlar", "VOD Kütüphanesi", "Sezonlar & Bölümler", "$userCount Hesap", "Yapılandırma")

            if (isLandscape) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    cards.forEachIndexed { index, card ->
                        HomeCard(
                            title = card.first,
                            icon = card.second,
                            color = card.third,
                            subtitle = subtitles[index],
                            modifier = Modifier.weight(1f).height(200.dp),
                            onClick = actions[index]
                        )
                    }
                }
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(2),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(cards.size) { index ->
                        HomeCard(
                            title = cards[index].first,
                            icon = cards[index].second,
                            color = cards[index].third,
                            subtitle = subtitles[index],
                            modifier = Modifier.height(140.dp),
                            onClick = actions[index]
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun HomeCard(
    title: String,
    icon: ImageVector,
    color: Color,
    subtitle: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(
                Brush.verticalGradient(
                    colors = listOf(color, color.copy(alpha = 0.5f))
                )
            )
            .clickable { onClick() }
            .focusable()
            .padding(12.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(
                imageVector = icon,
                contentDescription = title,
                tint = Color.White,
                modifier = Modifier.size(40.dp)
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = title,
                color = Color.White,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = subtitle,
                color = Color.White.copy(alpha = 0.8f),
                fontSize = 10.sp,
                textAlign = TextAlign.Center
            )
        }
    }
}

// ================= KULLANICILAR EKRANI =================
@Composable
fun UsersScreen(
    users: List<IptvUser>,
    selectedUser: IptvUser?,
    isCheckingLinks: Boolean,
    checkProgress: Int,
    checkTotal: Int,
    removedCount: Int,
    showCheckResult: Boolean,
    onUserSelect: (IptvUser) -> Unit,
    onUserDelete: (IptvUser) -> Unit,
    onAddClick: () -> Unit,
    onCheckLinks: () -> Unit,
    onDismissResult: () -> Unit,
    onBack: () -> Unit
) {
    val activeCount = users.count { it.isActive }

    Box(modifier = Modifier.fillMaxSize().background(Color(0xFF0D1B2A))) {
        Column(modifier = Modifier.fillMaxSize().padding(20.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Default.ArrowBack, contentDescription = "Geri", tint = Color.White)
                    }
                    Column {
                        Text("KULLANICILAR", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                        Text("Toplam: ${users.size} | Aktif: $activeCount", color = Color.Gray, fontSize = 11.sp)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = onCheckLinks,
                        modifier = Modifier.height(44.dp),
                        enabled = users.isNotEmpty() && !isCheckingLinks
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = null, tint = Color(0xFF00A8FF), modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("LİNK KONTROL", color = Color(0xFF00A8FF), fontSize = 12.sp)
                    }
                    Button(onClick = onAddClick, modifier = Modifier.height(44.dp)) {
                        Icon(Icons.Default.Add, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("TOPLU EKLE", fontSize = 12.sp)
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            if (users.isEmpty()) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(Icons.Default.Person, contentDescription = null, tint = Color.Gray, modifier = Modifier.size(56.dp))
                        Spacer(modifier = Modifier.height(12.dp))
                        Text("Henüz kullanıcı eklenmedi", color = Color.Gray, fontSize = 15.sp)
                        Text("Toplu link ekleyerek başlayabilirsiniz", color = Color.Gray, fontSize = 11.sp)
                    }
                }
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 300.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(users) { user ->
                        UserCard(
                            user = user,
                            isSelected = selectedUser?.id == user.id,
                            onClick = { onUserSelect(user) },
                            onDelete = { onUserDelete(user) }
                        )
                    }
                }
            }
        }

        if (isCheckingLinks) {
            Box(
                modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.8f)),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    modifier = Modifier.width(350.dp).clip(RoundedCornerShape(16.dp)).background(Color(0xFF1B263B)).padding(28.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text("LİNKLER KONTROL EDİLİYOR", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    Spacer(modifier = Modifier.height(16.dp))
                    CircularProgressIndicator(
                        progress = { if (checkTotal > 0) checkProgress.toFloat() / checkTotal.toFloat() else 0f },
                        modifier = Modifier.size(56.dp)
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                    Text("İlerleme: $checkProgress / $checkTotal", color = Color.White, fontSize = 13.sp)
                    Text("Çalışmayan linkler otomatik silinecek", color = Color.Gray, fontSize = 11.sp)
                }
            }
        }

        if (showCheckResult) {
            AlertDialog(
                onDismissRequest = { onDismissResult() },
                title = { Text("Kontrol Tamamlandı", color = Color.White) },
                text = {
                    Column {
                        Text("Tüm kullanıcı linkleri kontrol edildi.", color = Color.White, fontSize = 13.sp)
                        Spacer(modifier = Modifier.height(6.dp))
                        if (removedCount > 0) {
                            Text("$removedCount çalışmayan kullanıcı silindi.", color = Color.Red, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        } else {
                            Text("Tüm kullanıcılar aktif.", color = Color.Green, fontSize = 13.sp)
                        }
                    }
                },
                confirmButton = {
                    Button(onClick = { onDismissResult() }) { Text("TAMAM") }
                },
                containerColor = Color(0xFF1B263B)
            )
        }
    }
}

@Composable
fun UserCard(
    user: IptvUser,
    isSelected: Boolean,
    onClick: () -> Unit,
    onDelete: () -> Unit
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .background(Color(0xFF1B263B))
            .border(
                width = if (isSelected) 2.dp else 0.dp,
                color = if (isSelected) Color(0xFF00A8FF) else Color.Transparent,
                shape = RoundedCornerShape(12.dp)
            )
            .clickable { onClick() }
            .focusable()
            .padding(12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier.size(40.dp).clip(RoundedCornerShape(20.dp)).background(Color(0xFF24344D)),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Default.Person, contentDescription = null, tint = Color.White, modifier = Modifier.size(24.dp))
            }
            Spacer(modifier = Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(user.username, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("Bitiş: ${user.expiryDate}", color = Color.Gray, fontSize = 10.sp)
            }
            Text(
                text = if (user.isActive) "AKTİF" else "PASİF",
                color = if (user.isActive) Color.Green else Color.Red,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 6.dp)
            )
            IconButton(onClick = onDelete) {
                Icon(Icons.Default.Delete, contentDescription = "Sil", tint = Color.Red, modifier = Modifier.size(18.dp))
            }
        }
    }
}

// ================= TOPLU LİNK EKLEME =================
@Composable
fun AddPlaylistsScreen(onStartTest: (List<String>) -> Unit, onBack: () -> Unit) {
    var inputText by remember { mutableStateOf("") }

    Column(modifier = Modifier.fillMaxSize().background(Color(0xFF0D1B2A)).padding(20.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(Icons.Default.ArrowBack, contentDescription = "Geri", tint = Color.White)
            }
            Text("TOPLU LİNK EKLE", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(modifier = Modifier.height(12.dp))
        Row(modifier = Modifier.fillMaxSize()) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Not defterinden kopyaladığın M3U/Xtream linklerini yapıştır. Her satır bir link. Sistem sadece ÇALIŞAN linkleri ekler.",
                    color = Color.Gray,
                    fontSize = 12.sp
                )
                Spacer(modifier = Modifier.height(10.dp))
                OutlinedTextField(
                    value = inputText,
                    onValueChange = { inputText = it },
                    label = { Text("Linkler (her satır bir link)") },
                    modifier = Modifier.fillMaxWidth().height(180.dp)
                )
            }
            Spacer(modifier = Modifier.width(16.dp))
            Column(
                modifier = Modifier.width(200.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text("Nasıl çalışır?", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                Spacer(modifier = Modifier.height(8.dp))
                Text("1. Linkleri yapıştır", color = Color.Gray, fontSize = 11.sp)
                Text("2. TEST ET VE EKLE bas", color = Color.Gray, fontSize = 11.sp)
                Text("3. Sistem test eder", color = Color.Gray, fontSize = 11.sp)
                Text("4. Çalışanlar eklenir", color = Color.Gray, fontSize = 11.sp)
                Spacer(modifier = Modifier.height(16.dp))
                Button(
                    onClick = {
                        if (inputText.isNotEmpty()) {
                            val lines = inputText.split("\n").filter { it.isNotBlank() }
                            onStartTest(lines)
                        }
                    },
                    modifier = Modifier.fillMaxWidth().height(48.dp)
                ) {
                    Text("TEST ET VE EKLE", fontSize = 12.sp)
                }
            }
        }
    }
}

// ================= TEST EKRANI =================
@Composable
fun TestingScreen(progress: Int, total: Int, working: Int) {
    Box(modifier = Modifier.fillMaxSize().background(Color(0xFF0D1B2A)), contentAlignment = Alignment.Center) {
        Column(
            modifier = Modifier.width(350.dp).clip(RoundedCornerShape(16.dp)).background(Color(0xFF1B263B)).padding(28.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text("LİNKLER TEST EDİLİYOR", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            Spacer(modifier = Modifier.height(16.dp))
            CircularProgressIndicator(
                progress = { if (total > 0) progress.toFloat() / total.toFloat() else 0f },
                modifier = Modifier.size(56.dp)
            )
            Spacer(modifier = Modifier.height(16.dp))
            Text("İlerleme: $progress / $total", color = Color.White, fontSize = 13.sp)
            Text("Çalışan Link: $working", color = Color.Green, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        }
    }
}

// ================= İÇERİK EKRANI (Canlı TV / Filmler - Responsive) =================
@Composable
fun ContentScreen(
    contentType: ContentType,
    user: IptvUser?,
    channels: List<Channel>,
    isLoading: Boolean,
    selectedCategory: String,
    onCategorySelect: (String) -> Unit,
    onItemClick: (Channel) -> Unit,
    onChangeUser: () -> Unit,
    onBack: () -> Unit
) {
    val title = if (contentType == ContentType.LIVE) "CANLI TV" else "FİLMLER"
    val filteredChannels = channels.filter { it.type == contentType }
    val categories = listOf("Tümü") + filteredChannels.map { it.category }.distinct()
    val visibleChannels = if (selectedCategory == "Tümü") filteredChannels else filteredChannels.filter { it.category == selectedCategory }
    val gridMinSize = if (contentType == ContentType.LIVE) 140.dp else 160.dp

    BoxWithConstraints(modifier = Modifier.fillMaxSize().background(Color(0xFF0D1B2A))) {
        val isLandscape = maxWidth > maxHeight

        Column(modifier = Modifier.fillMaxSize()) {
            // Üst bar
            Row(
                modifier = Modifier.fillMaxWidth().background(Color(0xFF1B263B)).padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack) {
                    Icon(Icons.Default.ArrowBack, contentDescription = "Geri", tint = Color.White)
                }
                Text(text = title, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                Spacer(modifier = Modifier.weight(1f))
                Text(
                    text = if (user != null) "Kullanıcı: ${user.username}" else "Kullanıcı yok",
                    color = Color.Gray,
                    fontSize = 12.sp
                )
                Spacer(modifier = Modifier.width(10.dp))
                TextButton(onClick = onChangeUser) {
                    Text("DEĞİŞTİR", color = Color(0xFF00A8FF), fontSize = 10.sp)
                }
            }

            if (user == null) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(Icons.Default.Person, contentDescription = null, tint = Color.Gray, modifier = Modifier.size(48.dp))
                        Spacer(modifier = Modifier.height(12.dp))
                        Text("Önce kullanıcı ekleyin", color = Color.Gray, fontSize = 14.sp)
                        Spacer(modifier = Modifier.height(12.dp))
                        Button(onClick = onChangeUser) { Text("KULLANICI EKLE") }
                    }
                }
            } else if (isLoading) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator(modifier = Modifier.size(48.dp))
                        Spacer(modifier = Modifier.height(12.dp))
                        Text("İçerikler yükleniyor...", color = Color.White, fontSize = 14.sp)
                    }
                }
            } else {
                if (isLandscape) {
                    Row(modifier = Modifier.fillMaxSize()) {
                        // Sol kategori
                        Column(
                            modifier = Modifier.width(160.dp).fillMaxHeight().background(Color(0xFF1B263B)).padding(8.dp)
                        ) {
                            Text("KATEGORİLER", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            Spacer(modifier = Modifier.height(8.dp))
                            LazyColumn {
                                items(categories) { category ->
                                    val isSelected = category == selectedCategory
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 2.dp)
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(if (isSelected) Color(0xFF00A8FF) else Color.Transparent)
                                            .clickable { onCategorySelect(category) }
                                            .focusable()
                                            .padding(horizontal = 8.dp, vertical = 8.dp)
                                    ) {
                                        Text(category, color = if (isSelected) Color.Black else Color.White, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            }
                        }
                        ContentGrid(visibleChannels, gridMinSize, onItemClick)
                    }
                } else {
                    Column(modifier = Modifier.fillMaxSize()) {
                        // Üst yatay kategori
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(categories) { category ->
                                val isSelected = category == selectedCategory
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(16.dp))
                                        .background(if (isSelected) Color(0xFF00A8FF) else Color(0xFF1B263B))
                                        .clickable { onCategorySelect(category) }
                                        .padding(horizontal = 14.dp, vertical = 8.dp)
                                ) {
                                    Text(category, color = if (isSelected) Color.Black else Color.White, fontSize = 11.sp)
                                }
                            }
                        }
                        ContentGrid(visibleChannels, gridMinSize, onItemClick)
                    }
                }
            }
        }
    }
}

@Composable
fun ContentGrid(channels: List<Channel>, minSize: androidx.compose.ui.unit.Dp, onItemClick: (Channel) -> Unit) {
    if (channels.isEmpty()) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("Bu kategoride içerik bulunamadı", color = Color.Gray, fontSize = 14.sp)
        }
    } else {
        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = minSize),
            modifier = Modifier.fillMaxSize().padding(10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(channels) { channel ->
                ContentCard(channel = channel, onClick = { onItemClick(channel) })
            }
        }
    }
}

// ================= DİZİLER EKRANI (Sezon/Bölüm) =================
@Composable
fun SeriesBrowserScreen(
    seriesData: Map<String, List<Channel>>,
    selectedSeriesTitle: String?,
    selectedSeasonNumber: Int?,
    isLoading: Boolean,
    user: IptvUser?,
    onSeriesSelect: (String) -> Unit,
    onSeasonSelect: (Int) -> Unit,
    onEpisodeClick: (Channel) -> Unit,
    onBack: () -> Unit,
    onChangeUser: () -> Unit
) {
    val selectedSeriesChannels = selectedSeriesTitle?.let { seriesData[it] } ?: emptyList()
    val seasonsMap = selectedSeriesChannels.groupBy { parseSeriesName(it.name).season }
    val currentTitle = when {
        selectedSeasonNumber != null -> "Sezon $selectedSeasonNumber"
        selectedSeriesTitle != null -> selectedSeriesTitle
        else -> "DİZİLER"
    }

    Column(modifier = Modifier.fillMaxSize().background(Color(0xFF0D1B2A))) {
        Row(
            modifier = Modifier.fillMaxWidth().background(Color(0xFF1B263B)).padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.Default.ArrowBack, contentDescription = "Geri", tint = Color.White)
            }
            Text(text = currentTitle, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(modifier = Modifier.weight(1f))
            Text(
                text = if (user != null) "Kullanıcı: ${user.username}" else "Kullanıcı yok",
                color = Color.Gray,
                fontSize = 12.sp
            )
            Spacer(modifier = Modifier.width(10.dp))
            TextButton(onClick = onChangeUser) {
                Text("DEĞİŞTİR", color = Color(0xFF00A8FF), fontSize = 10.sp)
            }
        }

        if (user == null) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Default.Person, contentDescription = null, tint = Color.Gray, modifier = Modifier.size(48.dp))
                    Spacer(modifier = Modifier.height(12.dp))
                    Text("Önce kullanıcı ekleyin", color = Color.Gray, fontSize = 14.sp)
                    Spacer(modifier = Modifier.height(12.dp))
                    Button(onClick = onChangeUser) { Text("KULLANICI EKLE") }
                }
            }
        } else if (isLoading) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator(modifier = Modifier.size(48.dp))
                    Spacer(modifier = Modifier.height(12.dp))
                    Text("Diziler yükleniyor...", color = Color.White, fontSize = 14.sp)
                }
            }
        } else if (seriesData.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("Dizi bulunamadı", color = Color.Gray, fontSize = 14.sp)
            }
        } else {
            when {
                selectedSeriesTitle == null -> {
                    // Dizi listesi
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(minSize = 150.dp),
                        modifier = Modifier.fillMaxSize().padding(10.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(seriesData.keys.toList()) { title ->
                            val poster = seriesData[title]?.firstOrNull()?.logo
                            SeriesCard(title = title, poster = poster, episodeCount = seriesData[title]?.size ?: 0) {
                                onSeriesSelect(title)
                            }
                        }
                    }
                }
                selectedSeasonNumber == null -> {
                    // Sezon listesi
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(minSize = 140.dp),
                        modifier = Modifier.fillMaxSize().padding(10.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(seasonsMap.keys.sorted()) { season ->
                            SeasonCard(season = season, episodeCount = seasonsMap[season]?.size ?: 0) {
                                onSeasonSelect(season)
                            }
                        }
                    }
                }
                else -> {
                    // Bölüm listesi
                    val episodes = seasonsMap[selectedSeasonNumber] ?: emptyList()
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(minSize = 160.dp),
                        modifier = Modifier.fillMaxSize().padding(10.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(episodes) { episode ->
                            EpisodeCard(episode = episode) {
                                onEpisodeClick(episode)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun SeriesCard(title: String, poster: String?, episodeCount: Int, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .height(180.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(Color(0xFF1E1E1E))
            .clickable { onClick() }
            .focusable(),
        contentAlignment = Alignment.Center
    ) {
        if (!poster.isNullOrEmpty()) {
            AsyncImage(
                model = ImageRequest.Builder(LocalContext.current)
                    .data(poster)
                    .crossfade(true)
                    .build(),
                contentDescription = title,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
                error = painterResource(id = android.R.drawable.ic_menu_report_image)
            )
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .background(Color.Black.copy(alpha = 0.7f))
                    .padding(6.dp)
            ) {
                Column {
                    Text(title, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("$episodeCount bölüm", color = Color.Gray, fontSize = 10.sp)
                }
            }
        } else {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(8.dp)) {
                Icon(Icons.Default.ThumbUp, contentDescription = null, tint = Color(0xFF9C27B0), modifier = Modifier.size(40.dp))
                Spacer(modifier = Modifier.height(6.dp))
                Text(title, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
                Text("$episodeCount bölüm", color = Color.Gray, fontSize = 10.sp)
            }
        }
    }
}

@Composable
fun SeasonCard(season: Int, episodeCount: Int, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .height(100.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(Color(0xFF1B263B))
            .clickable { onClick() }
            .focusable()
            .padding(12.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(Icons.Default.List, contentDescription = null, tint = Color(0xFF00A8FF), modifier = Modifier.size(32.dp))
            Spacer(modifier = Modifier.height(6.dp))
            Text("Sezon $season", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            Text("$episodeCount bölüm", color = Color.Gray, fontSize = 11.sp)
        }
    }
}

@Composable
fun EpisodeCard(episode: Channel, onClick: () -> Unit) {
    val info = parseSeriesName(episode.name)
    Box(
        modifier = Modifier
            .height(90.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(Color(0xFF1E1E1E))
            .clickable { onClick() }
            .focusable()
            .padding(10.dp),
        contentAlignment = Alignment.Center
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.PlayArrow, contentDescription = null, tint = Color(0xFF00A8FF), modifier = Modifier.size(32.dp))
            Spacer(modifier = Modifier.width(8.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = info.episodeLabel.ifEmpty { episode.name },
                    color = Color.White,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

// ================= İÇERİK KARTI (HD Kapak) =================
@Composable
fun ContentCard(channel: Channel, onClick: () -> Unit) {
    val isVod = channel.type == ContentType.MOVIE || channel.type == ContentType.SERIES
    val fallbackIcon = when (channel.type) {
        ContentType.MOVIE -> Icons.Default.Star
        ContentType.SERIES -> Icons.Default.ThumbUp
        else -> Icons.Default.PlayArrow
    }

    Box(
        modifier = Modifier
            .height(if (isVod) 160.dp else 110.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(Color(0xFF1E1E1E))
            .clickable { onClick() }
            .focusable(),
        contentAlignment = Alignment.Center
    ) {
        if (!channel.logo.isNullOrEmpty()) {
            AsyncImage(
                model = ImageRequest.Builder(LocalContext.current)
                    .data(channel.logo)
                    .crossfade(true)
                    .build(),
                contentDescription = channel.name,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
                error = painterResource(id = android.R.drawable.ic_menu_report_image)
            )
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .background(Color.Black.copy(alpha = 0.7f))
                    .padding(5.dp)
            ) {
                Text(
                    text = channel.name,
                    color = Color.White,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        } else {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(6.dp)) {
                Icon(
                    imageVector = fallbackIcon,
                    contentDescription = null,
                    tint = Color(0xFF00A8FF),
                    modifier = Modifier.size(if (isVod) 36.dp else 28.dp)
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = channel.name,
                    color = Color.White,
                    fontSize = 11.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center
                )
            }
        }
    }
}

// ================= OYNATICI =================
@Composable
fun PlayerScreen(exoPlayer: ExoPlayer, channelName: String, onBackClick: () -> Unit) {
    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                PlayerView(ctx).apply {
                    player = exoPlayer
                    useController = true
                }
            }
        )
        Row(
            modifier = Modifier.align(Alignment.TopStart).padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBackClick) {
                Icon(Icons.Default.ArrowBack, contentDescription = "Geri", tint = Color.White)
            }
            Text(text = channelName, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
        }
    }
}

// ================= AYARLAR =================
@Composable
fun SettingsScreen(onClearAll: () -> Unit, onBack: () -> Unit) {
    Column(modifier = Modifier.fillMaxSize().background(Color(0xFF0D1B2A)).padding(20.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(Icons.Default.ArrowBack, contentDescription = "Geri", tint = Color.White)
            }
            Text("AYARLAR", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(modifier = Modifier.height(16.dp))
        Box(modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Color(0xFF1B263B)).padding(14.dp)) {
            Column {
                Text("Uygulama Bilgisi", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                Spacer(modifier = Modifier.height(4.dp))
                Text("IPTV Pro v2.0", color = Color.Gray, fontSize = 12.sp)
                Text("Responsive tasarım, sezonluk dizi desteği", color = Color.Gray, fontSize = 10.sp)
            }
        }
        Spacer(modifier = Modifier.height(10.dp))
        Box(modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Color(0xFF1B263B)).padding(14.dp)) {
            Column {
                Text("Tehlikeli Bölge", color = Color.Red, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                Spacer(modifier = Modifier.height(4.dp))
                Text("Tüm kullanıcıları kalıcı olarak siler.", color = Color.Gray, fontSize = 10.sp)
                Spacer(modifier = Modifier.height(8.dp))
                Button(onClick = onClearAll, colors = ButtonDefaults.buttonColors(containerColor = Color.Red)) {
                    Text("TÜM KULLANICILARI SİL", color = Color.White, fontSize = 11.sp)
                }
            }
        }
    }
}

// ================= YARDIMCI FONKSİYONLAR =================
fun getCurrentDateTime(): String {
    val sdf = SimpleDateFormat("dd MMMM yyyy EEEE • HH:mm", Locale("tr"))
    return sdf.format(Date())
}

fun parseSeriesName(name: String): SeriesInfo {
    val regex = Regex("(.+?)\\s*[Ss](\\d{1,2})\\s*[Ee](\\d{1,3})")
    val match = regex.find(name)
    if (match != null) {
        val title = match.groupValues[1].trim()
        val season = match.groupValues[2].toInt()
        val episode = match.groupValues[3].padStart(2, '0')
        return SeriesInfo(title, season, "Bölüm $episode")
    }
    val seasonRegex = Regex("(.+?)\\s*(?:Sezon|Season)\\s*(\\d{1,2})", RegexOption.IGNORE_CASE)
    val seasonMatch = seasonRegex.find(name)
    if (seasonMatch != null) {
        val title = seasonMatch.groupValues[1].trim()
        val season = seasonMatch.groupValues[2].toInt()
        return SeriesInfo(title, season, name.substringAfter(seasonMatch.value).trim())
    }
    return SeriesInfo(name.trim(), 1, "")
}

suspend fun testPlaylistUrl(url: String): Boolean {
    return withContext(Dispatchers.IO) {
        try {
            val connection = URL(url).openConnection() as HttpURLConnection
            connection.connectTimeout = 5000
            connection.readTimeout = 5000
            connection.requestMethod = "GET"
            val responseCode = connection.responseCode
            if (responseCode == HttpURLConnection.HTTP_OK) {
                val content = connection.inputStream.bufferedReader().use { it.readText() }
                content.contains("#EXTINF") || content.contains("m3u")
            } else false
        } catch (e: Exception) {
            false
        }
    }
}

fun generateRandomFutureDate(): String {
    val calendar = Calendar.getInstance()
    calendar.add(Calendar.MONTH, (1..12).random())
    val sdf = SimpleDateFormat("dd.MM.yyyy", Locale.getDefault())
    return sdf.format(calendar.time)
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
            if (parts.size > 1) currentName = parts.last().trim()
        } else if (line.trim().isNotEmpty() && !line.startsWith("#")) {
            val streamUrl = line.trim()
            val type = detectContentType(streamUrl, currentCategory)
            channels.add(Channel(currentName, streamUrl, currentLogo, currentCategory, type))
        }
    }
    return channels
}

fun detectContentType(url: String, category: String): ContentType {
    if (url.contains("/movie/", ignoreCase = true)) return ContentType.MOVIE
    if (url.contains("/series/", ignoreCase = true)) return ContentType.SERIES
    val catLower = category.lowercase()
    if (catLower.contains("movie") || catLower.contains("film") || catLower.contains("vod")) return ContentType.MOVIE
    if (catLower.contains("series") || catLower.contains("dizi")) return ContentType.SERIES
    return ContentType.LIVE
}
