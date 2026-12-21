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
import kotlinx.coroutines.Dispatchers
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

    var testProgress by remember { mutableStateOf(0) }
    var totalLinks by remember { mutableStateOf(0) }
    var workingLinks by remember { mutableStateOf(0) }

    // Link kontrol durumu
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

    when (currentScreen) {
        ScreenState.HOME -> HomeScreen(
            userCount = users.size,
            activeCount = users.count { it.isActive },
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

        ScreenState.CONTENT -> ContentScreen(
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

// ================= ANA SAYFA =================
@Composable
fun HomeScreen(
    userCount: Int,
    activeCount: Int,
    onLiveTv: () -> Unit,
    onMovies: () -> Unit,
    onSeries: () -> Unit,
    onUsers: () -> Unit,
    onSettings: () -> Unit
) {
    Column(
        modifier = Modifier.fillMaxSize().background(Color(0xFF0D1B2A)).padding(24.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text(
                    text = "IPTV PRO",
                    color = Color.White,
                    fontSize = 28.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "Aktif Kullanıcı: $activeCount / $userCount",
                    color = Color(0xFF00A8FF),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }

        Spacer(modifier = Modifier.height(24.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            HomeCard("CANLI TV", Icons.Default.PlayArrow, Color(0xFFE50914), "Canlı Yayınlar", Modifier.weight(1f).height(200.dp), onLiveTv)
            HomeCard("FİLMLER", Icons.Default.Star, Color(0xFFFF9800), "VOD Kütüphanesi", Modifier.weight(1f).height(200.dp), onMovies)
            HomeCard("DİZİLER", Icons.Default.ThumbUp, Color(0xFF9C27B0), "Sezonlar & Bölümler", Modifier.weight(1f).height(200.dp), onSeries)
            HomeCard("KULLANICILAR", Icons.Default.Person, Color(0xFF2196F3), "$userCount Hesap", Modifier.weight(1f).height(200.dp), onUsers)
            HomeCard("AYARLAR", Icons.Default.Settings, Color(0xFF607D8B), "Yapılandırma", Modifier.weight(1f).height(200.dp), onSettings)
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
            .clip(RoundedCornerShape(16.dp))
            .background(
                Brush.verticalGradient(
                    colors = listOf(color, color.copy(alpha = 0.5f))
                )
            )
            .clickable { onClick() }
            .focusable()
            .padding(16.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(
                imageVector = icon,
                contentDescription = title,
                tint = Color.White,
                modifier = Modifier.size(48.dp)
            )
            Spacer(modifier = Modifier.height(12.dp))
            Text(
                text = title,
                color = Color.White,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = subtitle,
                color = Color.White.copy(alpha = 0.8f),
                fontSize = 11.sp,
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
        Column(modifier = Modifier.fillMaxSize().padding(24.dp)) {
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
                        Text(
                            text = "KULLANICILAR",
                            color = Color.White,
                            fontSize = 22.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Toplam: ${users.size} | Aktif: $activeCount",
                            color = Color.Gray,
                            fontSize = 12.sp
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = onCheckLinks,
                        modifier = Modifier.height(48.dp),
                        enabled = users.isNotEmpty() && !isCheckingLinks
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = null, tint = Color(0xFF00A8FF))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("LİNK KONTROL", color = Color(0xFF00A8FF))
                    }
                    Button(onClick = onAddClick, modifier = Modifier.height(48.dp)) {
                        Icon(Icons.Default.Add, contentDescription = null, tint = Color.White)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("TOPLU LİNK EKLE")
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            if (users.isEmpty()) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(Icons.Default.Person, contentDescription = null, tint = Color.Gray, modifier = Modifier.size(64.dp))
                        Spacer(modifier = Modifier.height(16.dp))
                        Text("Henüz kullanıcı eklenmedi", color = Color.Gray, fontSize = 16.sp)
                        Text("Sağ üstteki butonla toplu link ekleyebilirsiniz", color = Color.Gray, fontSize = 12.sp)
                    }
                }
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 320.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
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

        // Link kontrol overlay'i
        if (isCheckingLinks) {
            Box(
                modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.8f)),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    modifier = Modifier.width(400.dp).clip(RoundedCornerShape(16.dp)).background(Color(0xFF1B263B)).padding(32.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text("LİNKLER KONTROL EDİLİYOR", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    Spacer(modifier = Modifier.height(20.dp))
                    CircularProgressIndicator(
                        progress = { if (checkTotal > 0) checkProgress.toFloat() / checkTotal.toFloat() else 0f },
                        modifier = Modifier.size(64.dp)
                    )
                    Spacer(modifier = Modifier.height(20.dp))
                    Text("İlerleme: $checkProgress / $checkTotal", color = Color.White, fontSize = 14.sp)
                    Text("Çalışmayan linkler otomatik silinecek", color = Color.Gray, fontSize = 12.sp)
                }
            }
        }

        // Kontrol sonuç dialog'u
        if (showCheckResult) {
            AlertDialog(
                onDismissRequest = { onDismissResult() },
                title = { Text("Kontrol Tamamlandı", color = Color.White) },
                text = {
                    Column {
                        Text("Tüm kullanıcı linkleri kontrol edildi.", color = Color.White)
                        Spacer(modifier = Modifier.height(8.dp))
                        if (removedCount > 0) {
                            Text("$removedCount çalışmayan kullanıcı otomatik olarak silindi.", color = Color.Red, fontWeight = FontWeight.Bold)
                        } else {
                            Text("Tüm kullanıcılar aktif, silinen kullanıcı olmadı.", color = Color.Green)
                        }
                    }
                },
                confirmButton = {
                    Button(onClick = { onDismissResult() }) {
                        Text("TAMAM")
                    }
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
            .padding(14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier.size(44.dp).clip(RoundedCornerShape(22.dp)).background(Color(0xFF24344D)),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Default.Person, contentDescription = null, tint = Color.White)
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = user.username,
                    color = Color.White,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "Bitiş: ${user.expiryDate}",
                    color = Color.Gray,
                    fontSize = 11.sp
                )
            }
            Text(
                text = if (user.isActive) "AKTİF" else "PASİF",
                color = if (user.isActive) Color.Green else Color.Red,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 8.dp)
            )
            IconButton(onClick = onDelete) {
                Icon(Icons.Default.Delete, contentDescription = "Sil", tint = Color.Red, modifier = Modifier.size(20.dp))
            }
        }
    }
}

// ================= TOPLU LİNK EKLEME =================
@Composable
fun AddPlaylistsScreen(onStartTest: (List<String>) -> Unit, onBack: () -> Unit) {
    var inputText by remember { mutableStateOf("") }

    Column(
        modifier = Modifier.fillMaxSize().background(Color(0xFF0D1B2A)).padding(24.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(Icons.Default.ArrowBack, contentDescription = "Geri", tint = Color.White)
            }
            Text(
                text = "TOPLU LİNK EKLE",
                color = Color.White,
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold
            )
        }

        Spacer(modifier = Modifier.height(16.dp))

        Row(modifier = Modifier.fillMaxSize()) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Not defterinden kopyaladığın M3U/Xtream linklerini aşağıya yapıştır. Her satır bir link olmalı. Sistem sadece ÇALIŞAN linkleri ekleyecektir.",
                    color = Color.Gray,
                    fontSize = 13.sp
                )
                Spacer(modifier = Modifier.height(12.dp))
                OutlinedTextField(
                    value = inputText,
                    onValueChange = { inputText = it },
                    label = { Text("Linkler (her satır bir link)") },
                    modifier = Modifier.fillMaxWidth().height(200.dp)
                )
            }
            Spacer(modifier = Modifier.width(24.dp))
            Column(
                modifier = Modifier.width(250.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text("Nasıl çalışır?", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                Spacer(modifier = Modifier.height(12.dp))
                Text("1. Linkleri yapıştır", color = Color.Gray, fontSize = 12.sp)
                Text("2. TEST ET VE EKLE butonuna bas", color = Color.Gray, fontSize = 12.sp)
                Text("3. Sistem her linki test eder", color = Color.Gray, fontSize = 12.sp)
                Text("4. Sadece çalışanlar eklenir", color = Color.Gray, fontSize = 12.sp)
                Spacer(modifier = Modifier.height(24.dp))
                Button(
                    onClick = {
                        if (inputText.isNotEmpty()) {
                            val lines = inputText.split("\n").filter { it.isNotBlank() }
                            onStartTest(lines)
                        }
                    },
                    modifier = Modifier.fillMaxWidth().height(52.dp)
                ) {
                    Text("TEST ET VE EKLE", fontSize = 13.sp)
                }
            }
        }
    }
}

// ================= TEST EKRANI =================
@Composable
fun TestingScreen(progress: Int, total: Int, working: Int) {
    Box(
        modifier = Modifier.fillMaxSize().background(Color(0xFF0D1B2A)),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier.width(400.dp).clip(RoundedCornerShape(16.dp)).background(Color(0xFF1B263B)).padding(32.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text("LİNKLER TEST EDİLİYOR", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Spacer(modifier = Modifier.height(20.dp))
            CircularProgressIndicator(
                progress = { if (total > 0) progress.toFloat() / total.toFloat() else 0f },
                modifier = Modifier.size(64.dp)
            )
            Spacer(modifier = Modifier.height(20.dp))
            Text("İlerleme: $progress / $total", color = Color.White, fontSize = 14.sp)
            Text("Çalışan Link: $working", color = Color.Green, fontSize = 14.sp, fontWeight = FontWeight.Bold)
        }
    }
}

// ================= İÇERİK EKRANI =================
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
    val title = when (contentType) {
        ContentType.LIVE -> "CANLI TV"
        ContentType.MOVIE -> "FİLMLER"
        ContentType.SERIES -> "DİZİLER"
    }

    val filteredChannels = channels.filter { it.type == contentType }
    val categories = listOf("Tümü") + filteredChannels.map { it.category }.distinct()
    val visibleChannels = if (selectedCategory == "Tümü") filteredChannels else filteredChannels.filter { it.category == selectedCategory }
    val gridMinSize = if (contentType == ContentType.LIVE) 150.dp else 180.dp

    Column(modifier = Modifier.fillMaxSize().background(Color(0xFF0D1B2A))) {
        Row(
            modifier = Modifier.fillMaxWidth().background(Color(0xFF1B263B)).padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.Default.ArrowBack, contentDescription = "Geri", tint = Color.White)
            }
            Text(text = title, color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Spacer(modifier = Modifier.weight(1f))
            Text(
                text = if (user != null) "Kullanıcı: ${user.username}" else "Kullanıcı seçilmedi",
                color = Color.Gray,
                fontSize = 13.sp
            )
            Spacer(modifier = Modifier.width(12.dp))
            TextButton(onClick = onChangeUser) {
                Text("KULLANICI DEĞİŞTİR", color = Color(0xFF00A8FF), fontSize = 11.sp)
            }
        }

        if (user == null) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Default.Person, contentDescription = null, tint = Color.Gray, modifier = Modifier.size(56.dp))
                    Spacer(modifier = Modifier.height(16.dp))
                    Text("İçerik görüntülemek için önce kullanıcı ekleyin", color = Color.Gray, fontSize = 15.sp)
                    Spacer(modifier = Modifier.height(16.dp))
                    Button(onClick = onChangeUser) {
                        Text("KULLANICI EKLE")
                    }
                }
            }
        } else if (isLoading) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator(modifier = Modifier.size(56.dp))
                    Spacer(modifier = Modifier.height(16.dp))
                    Text("İçerikler yükleniyor...", color = Color.White, fontSize = 15.sp)
                }
            }
        } else {
            Row(modifier = Modifier.fillMaxSize()) {
                Column(
                    modifier = Modifier.width(170.dp).fillMaxHeight().background(Color(0xFF1B263B)).padding(10.dp)
                ) {
                    Text("KATEGORİLER", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    Spacer(modifier = Modifier.height(10.dp))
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
                                    .padding(horizontal = 10.dp, vertical = 8.dp)
                            ) {
                                Text(
                                    text = category,
                                    color = if (isSelected) Color.Black else Color.White,
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }

                if (visibleChannels.isEmpty()) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text("Bu kategoride içerik bulunamadı", color = Color.Gray, fontSize = 15.sp)
                    }
                } else {
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(minSize = gridMinSize),
                        modifier = Modifier.fillMaxSize().padding(12.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        items(visibleChannels) { channel ->
                            ContentCard(channel = channel, onClick = { onItemClick(channel) })
                        }
                    }
                }
            }
        }
    }
}

// ================= İÇERİK KARTI (Logo/Kapak destekli) =================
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
            .height(if (isVod) 180.dp else 120.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(Color(0xFF1E1E1E))
            .clickable { onClick() }
            .focusable(),
        contentAlignment = Alignment.Center
    ) {
        if (!channel.logo.isNullOrEmpty()) {
            AsyncImage(
                model = channel.logo,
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
                    .padding(6.dp)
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
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.padding(8.dp)
            ) {
                Icon(
                    imageVector = fallbackIcon,
                    contentDescription = null,
                    tint = Color(0xFF00A8FF),
                    modifier = Modifier.size(if (isVod) 44.dp else 32.dp)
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
            modifier = Modifier.align(Alignment.TopStart).padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBackClick) {
                Icon(Icons.Default.ArrowBack, contentDescription = "Geri", tint = Color.White)
            }
            Text(text = channelName, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
        }
    }
}

// ================= AYARLAR =================
@Composable
fun SettingsScreen(onClearAll: () -> Unit, onBack: () -> Unit) {
    Column(modifier = Modifier.fillMaxSize().background(Color(0xFF0D1B2A)).padding(24.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(Icons.Default.ArrowBack, contentDescription = "Geri", tint = Color.White)
            }
            Text("AYARLAR", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(modifier = Modifier.height(20.dp))
        Box(
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Color(0xFF1B263B)).padding(16.dp)
        ) {
            Column {
                Text("Uygulama Bilgisi", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                Spacer(modifier = Modifier.height(6.dp))
                Text("IPTV Pro v1.2", color = Color.Gray, fontSize = 13.sp)
                Text("Yatay ekran destekli IPTV oynatıcı", color = Color.Gray, fontSize = 11.sp)
            }
        }
        Spacer(modifier = Modifier.height(12.dp))
        Box(
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Color(0xFF1B263B)).padding(16.dp)
        ) {
            Column {
                Text("Tehlikeli Bölge", color = Color.Red, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                Spacer(modifier = Modifier.height(6.dp))
                Text("Tüm kullanıcıları ve verileri kalıcı olarak siler.", color = Color.Gray, fontSize = 11.sp)
                Spacer(modifier = Modifier.height(10.dp))
                Button(
                    onClick = onClearAll,
                    colors = ButtonDefaults.buttonColors(containerColor = Color.Red)
                ) {
                    Text("TÜM KULLANICILARI SİL", color = Color.White, fontSize = 12.sp)
                }
            }
        }
    }
}

// ================= YARDIMCI FONKSİYONLAR =================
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
