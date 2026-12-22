package com.iptv.pro

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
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
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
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
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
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

enum class ContentType { LIVE, MOVIE, SERIES }

data class Channel(val name: String, val url: String, val logo: String? = null, val category: String = "Genel", val type: ContentType = ContentType.LIVE, val platform: String = "Diğer")
data class IptvUser(
    val id: String, val username: String, val playlistUrl: String, val expiryDate: String, val isActive: Boolean, 
    val channelCount: Int = 0, val maxConnections: Int = 1, val activeConnections: Int = 0, val hiddenCategories: List<String> = emptyList()
)
data class SeriesInfo(val title: String, val season: Int, val episodeLabel: String)
data class LinkTestResult(val isValid: Boolean, val maxConnections: Int, val activeConnections: Int)

object UserStorage {
    private const val PREFS_NAME = "iptv_pro_prefs"
    private const val KEY_USERS = "users"
    fun save(context: Context, users: List<IptvUser>) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val jsonArray = JSONArray()
        users.forEach { user ->
            val obj = JSONObject().apply {
                put("id", user.id); put("username", user.username); put("playlistUrl", user.playlistUrl)
                put("expiryDate", user.expiryDate); put("isActive", user.isActive); put("channelCount", user.channelCount)
                put("maxConnections", user.maxConnections); put("activeConnections", user.activeConnections)
                put("hiddenCategories", JSONArray(user.hiddenCategories))
            }
            jsonArray.put(obj)
        }
        prefs.edit().putString(KEY_USERS, jsonArray.toString()).apply()
    }
    fun load(context: Context): List<IptvUser> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val jsonStr = prefs.getString(KEY_USERS, null) ?: return emptyList()
        return try {
            val jsonArray = JSONArray(jsonStr)
            List(jsonArray.length()) { i ->
                val obj = jsonArray.getJSONObject(i)
                val hiddenArr = obj.optJSONArray("hiddenCategories")
                val hiddenList = mutableListOf<String>()
                if (hiddenArr != null) for (j in 0 until hiddenArr.length()) hiddenList.add(hiddenArr.getString(j))
                IptvUser(
                    id = obj.optString("id"), username = obj.optString("username"), playlistUrl = obj.optString("playlistUrl"),
                    expiryDate = obj.optString("expiryDate"), isActive = obj.optBoolean("isActive", true),
                    channelCount = obj.optInt("channelCount", 0), maxConnections = obj.optInt("maxConnections", 1),
                    activeConnections = obj.optInt("activeConnections", 0), hiddenCategories = hiddenList
                )
            }
        } catch (e: Exception) { emptyList() }
    }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(
                primary = Color(0xFFE50914), background = Color(0xFF141414), surface = Color(0xFF181818), surfaceVariant = Color(0xFF2F2F2F)
            )) {
                IptvApp()
            }
        }
    }
}

enum class ScreenState { HOME, USERS, ADD_PLAYLISTS, TESTING, CONTENT, PLAYER, SETTINGS, EDIT_USER, QR_UPLOAD, HIDE_CATEGORIES }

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
    var selectedPlatform by remember { mutableStateOf("Tümü") }
    var selectedChannel by remember { mutableStateOf<Channel?>(null) }
    var selectedSeriesTitle by remember { mutableStateOf<String?>(null) }
    var selectedSeasonNumber by remember { mutableStateOf<Int?>(null) }
    var currentTime by remember { mutableStateOf(getCurrentDateTime()) }
    
    LaunchedEffect(Unit) { while (true) { currentTime = getCurrentDateTime(); delay(30000) } }
    
    var testProgress by remember { mutableStateOf(0) }
    var totalLinks by remember { mutableStateOf(0) }
    var workingLinks by remember { mutableStateOf(0) }
    var isCheckingLinks by remember { mutableStateOf(false) }
    var checkProgress by remember { mutableStateOf(0) }
    var checkTotal by remember { mutableStateOf(0) }
    var removedCount by remember { mutableStateOf(0) }
    var showCheckResult by remember { mutableStateOf(false) }
    var editingUser by remember { mutableStateOf<IptvUser?>(null) }

    val exoPlayer = remember { ExoPlayer.Builder(context).build().apply { playWhenReady = true } }
    DisposableEffect(Unit) { onDispose { exoPlayer.release() } }

    BackHandler(enabled = currentScreen != ScreenState.HOME) {
        when (currentScreen) {
            ScreenState.PLAYER -> { exoPlayer.stop(); currentScreen = ScreenState.CONTENT }
            else -> currentScreen = ScreenState.HOME
        }
    }

    val loadChannelsForUser: (IptvUser) -> Unit = { user ->
        isLoadingChannels = true; channels = emptyList(); selectedCategory = "Tümü"; selectedPlatform = "Tümü"
        selectedSeriesTitle = null; selectedSeasonNumber = null
        coroutineScope.launch {
            try {
                val chs = withContext(Dispatchers.IO) { parseM3uPlaylist(user.playlistUrl) }
                channels = chs
                val updatedUser = user.copy(channelCount = chs.size)
                selectedUser = updatedUser
                val updatedUsers = users.map { if (it.id == user.id) updatedUser else it }
                users = updatedUsers; UserStorage.save(context, updatedUsers)
            } catch (e: Exception) { channels = emptyList() }
            finally { isLoadingChannels = false }
        }
    }

    val seriesGrouped = remember(channels) { 
        channels.filter { it.type == ContentType.SERIES }.groupBy { it.platform }.mapValues { (_, chs) -> chs.groupBy { parseSeriesName(it.name).title } }
    }

    when (currentScreen) {
        ScreenState.HOME -> PremiumHomeScreen(
            userCount = users.size, activeCount = users.count { it.isActive }, currentTime = currentTime,
            onLiveTv = { currentContentType = ContentType.LIVE; currentScreen = ScreenState.CONTENT; val u = selectedUser ?: users.firstOrNull(); selectedUser = u; if (u != null) loadChannelsForUser(u) },
            onMovies = { currentContentType = ContentType.MOVIE; currentScreen = ScreenState.CONTENT; val u = selectedUser ?: users.firstOrNull(); selectedUser = u; if (u != null) loadChannelsForUser(u) },
            onSeries = { currentContentType = ContentType.SERIES; currentScreen = ScreenState.CONTENT; selectedSeriesTitle = null; selectedSeasonNumber = null; selectedPlatform = "Tümü"; val u = selectedUser ?: users.firstOrNull(); selectedUser = u; if (u != null) loadChannelsForUser(u) },
            onUsers = { currentScreen = ScreenState.USERS },
            onSettings = { currentScreen = ScreenState.SETTINGS }
        )
        ScreenState.USERS -> UsersScreen(
            users = users, selectedUser = selectedUser, isCheckingLinks = isCheckingLinks, checkProgress = checkProgress, checkTotal = checkTotal, removedCount = removedCount, showCheckResult = showCheckResult,
            onUserSelect = { selectedUser = it; currentScreen = ScreenState.HOME },
            onUserDelete = { val upd = users.filter { u -> u.id != it.id }; users = upd; UserStorage.save(context, upd); if (selectedUser?.id == it.id) selectedUser = null },
            onUserEdit = { editingUser = it; currentScreen = ScreenState.EDIT_USER },
            onAddClick = { currentScreen = ScreenState.ADD_PLAYLISTS },
            onQrUpload = { currentScreen = ScreenState.QR_UPLOAD },
            onCheckLinks = {
                isCheckingLinks = true; checkProgress = 0; checkTotal = users.size; removedCount = 0
                coroutineScope.launch {
                    val valid = mutableListOf<IptvUser>(); var rem = 0
                    for ((idx, user) in users.withIndex()) {
                        checkProgress = idx + 1
                        val testResult = testPlaylistUrl(user.playlistUrl)
                        if (testResult.isValid) {
                            valid.add(user.copy(maxConnections = testResult.maxConnections, activeConnections = testResult.activeConnections))
                        } else {
                            rem++
                        }
                    }
                    users = valid; UserStorage.save(context, valid); removedCount = rem; isCheckingLinks = false; showCheckResult = true
                }
            },
            onDismissResult = { showCheckResult = false }, onBack = { currentScreen = ScreenState.HOME }
        )
        ScreenState.EDIT_USER -> editingUser?.let { user ->
            EditUserScreen(user = user, onSave = { upd ->
                val updUsers = users.map { if (it.id == upd.id) upd else it }
                users = updUsers; UserStorage.save(context, updUsers)
                if (selectedUser?.id == user.id) selectedUser = upd
                currentScreen = ScreenState.USERS
            }, onBack = { currentScreen = ScreenState.USERS })
        } ?: run { currentScreen = ScreenState.USERS }
        ScreenState.QR_UPLOAD -> QrUploadScreen(onLinkReceived = { link ->
            coroutineScope.launch {
                val testResult = testPlaylistUrl(link)
                if (testResult.isValid) {
                    val newUser = IptvUser(
                        id = UUID.randomUUID().toString(), username = "Kullanici_${users.size + 1}", 
                        playlistUrl = link, expiryDate = generateRandomFutureDate(), isActive = true,
                        maxConnections = testResult.maxConnections, activeConnections = testResult.activeConnections
                    )
                    val upd = users + newUser; users = upd; UserStorage.save(context, upd)
                    Toast.makeText(context, "Link ve bağlantı bilgileri eklendi!", Toast.LENGTH_LONG).show(); currentScreen = ScreenState.USERS
                } else { Toast.makeText(context, "Link çalışmıyor!", Toast.LENGTH_LONG).show() }
            }
        }, onBack = { currentScreen = ScreenState.USERS })
        ScreenState.ADD_PLAYLISTS -> AddPlaylistsScreen(onStartTest = { links ->
            totalLinks = links.size; testProgress = 0; workingLinks = 0; currentScreen = ScreenState.TESTING
            coroutineScope.launch {
                val valid = mutableListOf<IptvUser>()
                for ((idx, link) in links.withIndex()) {
                    testProgress = idx + 1
                    val testResult = testPlaylistUrl(link)
                    if (testResult.isValid) {
                        valid.add(IptvUser(
                            id = UUID.randomUUID().toString(), username = "Kullanici_${users.size + valid.size + 1}", 
                            playlistUrl = link.trim(), expiryDate = generateRandomFutureDate(), isActive = true,
                            maxConnections = testResult.maxConnections, activeConnections = testResult.activeConnections
                        ))
                        workingLinks++
                    }
                }
                val upd = users + valid; users = upd; UserStorage.save(context, upd); currentScreen = ScreenState.USERS
            }
        }, onBack = { currentScreen = ScreenState.USERS })
        ScreenState.TESTING -> TestingScreen(progress = testProgress, total = totalLinks, working = workingLinks)
        ScreenState.CONTENT -> {
            if (currentContentType == ContentType.SERIES) {
                SeriesBrowserScreen(
                    seriesGrouped = seriesGrouped, selectedPlatform = selectedPlatform, selectedSeriesTitle = selectedSeriesTitle, selectedSeasonNumber = selectedSeasonNumber, 
                    isLoading = isLoadingChannels, user = selectedUser,
                    onPlatformSelect = { selectedPlatform = it; selectedSeriesTitle = null; selectedSeasonNumber = null },
                    onSeriesSelect = { title -> selectedSeriesTitle = title; selectedSeasonNumber = null },
                    onSeasonSelect = { season -> selectedSeasonNumber = season },
                    onEpisodeClick = { channel -> selectedChannel = channel; exoPlayer.setMediaItem(MediaItem.fromUri(channel.url)); exoPlayer.prepare(); exoPlayer.play(); currentScreen = ScreenState.PLAYER },
                    onBack = { when { selectedSeasonNumber != null -> selectedSeasonNumber = null; selectedSeriesTitle != null -> selectedSeriesTitle = null; else -> currentScreen = ScreenState.HOME } },
                    onChangeUser = { currentScreen = ScreenState.USERS }
                )
            } else {
                PremiumContentScreen(
                    contentType = currentContentType, user = selectedUser, channels = channels, isLoading = isLoadingChannels, 
                    selectedCategory = selectedCategory, selectedPlatform = selectedPlatform,
                    onCategorySelect = { selectedCategory = it }, onPlatformSelect = { selectedPlatform = it },
                    onItemClick = { channel -> selectedChannel = channel; exoPlayer.setMediaItem(MediaItem.fromUri(channel.url)); exoPlayer.prepare(); exoPlayer.play(); currentScreen = ScreenState.PLAYER },
                    onChangeUser = { currentScreen = ScreenState.USERS }, onBack = { currentScreen = ScreenState.HOME }
                )
            }
        }
        ScreenState.PLAYER -> PlayerScreen(exoPlayer = exoPlayer, channelName = selectedChannel?.name ?: "", onBackClick = { exoPlayer.stop(); currentScreen = ScreenState.CONTENT })
        ScreenState.SETTINGS -> SettingsScreen(
            user = selectedUser, channels = channels,
            onToggleCategory = { cat ->
                selectedUser?.let { u ->
                    val newHidden = if (u.hiddenCategories.contains(cat)) u.hiddenCategories.filter { it != cat } else u.hiddenCategories + cat
                    val upd = u.copy(hiddenCategories = newHidden)
                    selectedUser = upd
                    val updUsers = users.map { if (it.id == u.id) upd else it }
                    users = updUsers; UserStorage.save(context, updUsers)
                }
            },
            onClearAll = { users = emptyList(); selectedUser = null; UserStorage.save(context, emptyList()) }, 
            onBack = { currentScreen = ScreenState.HOME }
        )
        else -> currentScreen = ScreenState.HOME
    }
}

@Composable
fun PremiumHomeScreen(userCount: Int, activeCount: Int, currentTime: String, onLiveTv: () -> Unit, onMovies: () -> Unit, onSeries: () -> Unit, onUsers: () -> Unit, onSettings: () -> Unit) {
    Box(modifier = Modifier.fillMaxSize().background(Color(0xFF141414))) {
        Box(modifier = Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xFF141414), Color(0xFF000000)))))
        LazyColumn(modifier = Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
            item {
                Spacer(modifier = Modifier.height(40.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("IPTV PRO", color = Color(0xFFE50914), fontSize = 28.sp, fontWeight = FontWeight.Black, letterSpacing = 1.sp)
                    Text(currentTime, color = Color.Gray, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                }
                Spacer(modifier = Modifier.height(8.dp))
                Text("Hoş geldiniz", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                Text("Aktif Hesap: $activeCount / $userCount", color = Color.Gray, fontSize = 14.sp)
                Spacer(modifier = Modifier.height(32.dp))
            }
            item {
                PremiumHeroBanner(onClick = onLiveTv)
                Spacer(modifier = Modifier.height(32.dp))
            }
            item {
                Text("HIZLI ERİŞİM", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(bottom = 16.dp))
            }
            item {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    PremiumNavCard("CANLI TV", Icons.Default.PlayArrow, Color(0xFFE50914), Modifier.weight(1f).height(120.dp), onLiveTv)
                    PremiumNavCard("FİLMLER", Icons.Default.Star, Color(0xFFFF9800), Modifier.weight(1f).height(120.dp), onMovies)
                }
                Spacer(modifier = Modifier.height(16.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    PremiumNavCard("DİZİLER", Icons.Default.ThumbUp, Color(0xFF9C27B0), Modifier.weight(1f).height(120.dp), onSeries)
                    PremiumNavCard("HESAPLAR", Icons.Default.Person, Color(0xFF2196F3), Modifier.weight(1f).height(120.dp), onUsers)
                }
            }
            item { Spacer(modifier = Modifier.height(40.dp)) }
        }
    }
}

@Composable
fun PremiumHeroBanner(onClick: () -> Unit) {
    var isPressed by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(if (isPressed) 0.98f else 1f)
    Box(
        modifier = Modifier.fillMaxWidth().height(220.dp).scale(scale).clip(RoundedCornerShape(16.dp)).background(Color(0xFF2F2F2F)).clickable { onClick() }.pointerInput(Unit) { detectHorizontalDragGestures { _, _ -> } }
    ) {
        Box(modifier = Modifier.fillMaxSize().background(Brush.linearGradient(listOf(Color(0xFFE50914).copy(alpha = 0.8f), Color(0xFF000000)))))
        Column(modifier = Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Bottom) {
            Text("SINIRSIZ EĞLENCE", color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Black)
            Spacer(modifier = Modifier.height(8.dp))
            Text("Binlerce kanal, film ve dizi. Kesintisiz ve yüksek çözünürlükte deneyim.", color = Color.White.copy(alpha = 0.9f), fontSize = 14.sp, maxLines = 2)
            Spacer(modifier = Modifier.height(16.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.PlayArrow, contentDescription = null, tint = Color.White, modifier = Modifier.size(24.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text("HEMEN İZLE", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
fun PremiumNavCard(title: String, icon: ImageVector, color: Color, modifier: Modifier = Modifier, onClick: () -> Unit) {
    var isPressed by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(if (isPressed) 0.95f else 1f)
    Box(
        modifier = modifier.scale(scale).clip(RoundedCornerShape(16.dp)).background(color.copy(alpha = 0.15f)).border(1.dp, color.copy(alpha = 0.3f), RoundedCornerShape(16.dp)).clickable { onClick() }.padding(16.dp),
        contentAlignment = Alignment.CenterStart
    ) {
        Column {
            Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(32.dp))
            Spacer(modifier = Modifier.height(12.dp))
            Text(title, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
fun PremiumContentScreen(contentType: ContentType, user: IptvUser?, channels: List<Channel>, isLoading: Boolean, selectedCategory: String, selectedPlatform: String, onCategorySelect: (String) -> Unit, onPlatformSelect: (String) -> Unit, onItemClick: (Channel) -> Unit, onChangeUser: () -> Unit, onBack: () -> Unit) {
    var searchQuery by remember { mutableStateOf("") }
    val title = if (contentType == ContentType.LIVE) "CANLI TV" else "FİLMLER"
    val visibleChannelsBase = if (user != null) channels.filter { !user.hiddenCategories.contains(it.category) } else channels
    val filteredByPlatform = if (selectedPlatform == "Tümü") visibleChannelsBase.filter { it.type == contentType } else visibleChannelsBase.filter { it.type == contentType && it.platform == selectedPlatform }
    val categories = listOf("Tümü") + filteredByPlatform.map { it.category }.distinct()
    val visibleChannels = if (selectedCategory == "Tümü") filteredByPlatform else filteredByPlatform.filter { it.category == selectedCategory }
    val platforms = listOf("Tümü") + visibleChannelsBase.filter { it.type == contentType }.map { it.platform }.distinct().sorted()
    val finalChannels = if (searchQuery.isBlank()) visibleChannels else visibleChannels.filter { it.name.contains(searchQuery, ignoreCase = true) }

    Box(modifier = Modifier.fillMaxSize().background(Color(0xFF141414))) {
        Column(modifier = Modifier.fillMaxSize()) {
            Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, "Geri", tint = Color.White) }
                Text(text = title, color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                Spacer(modifier = Modifier.weight(1f))
                if (user != null) { Text(user.username, color = Color.Gray, fontSize = 12.sp); Spacer(modifier = Modifier.width(8.dp)) }
                IconButton(onClick = onChangeUser) { Icon(Icons.Default.SwapHoriz, "Değiştir", tint = Color(0xFFE50914)) }
            }
            OutlinedTextField(
                value = searchQuery, onValueChange = { searchQuery = it },
                placeholder = { Text("Ara...", fontSize = 14.sp, color = Color.Gray) },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, tint = Color.Gray, modifier = Modifier.size(20.dp)) },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp).height(48.dp),
                shape = RoundedCornerShape(8.dp),
                colors = OutlinedTextFieldDefaults.colors(unfocusedBorderColor = Color.Transparent, focusedBorderColor = Color(0xFFE50914), focusedContainerColor = Color(0xFF2F2F2F), unfocusedContainerColor = Color(0xFF2F2F2F))
            )
            Spacer(modifier = Modifier.height(16.dp))
            if (user == null) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("Önce bir hesap seçmelisiniz", color = Color.Gray) }
            } else if (isLoading) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = Color(0xFFE50914)) }
            } else {
                LazyColumn(modifier = Modifier.fillMaxSize()) {
                    item {
                        LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            items(platforms) { platform ->
                                val sel = platform == selectedPlatform
                                Text(text = platform, color = if (sel) Color.White else Color.Gray, fontSize = 14.sp, fontWeight = if (sel) FontWeight.Bold else FontWeight.Normal,
                                    modifier = Modifier.clip(RoundedCornerShape(20.dp)).background(if (sel) Color(0xFFE50914) else Color.Transparent).clickable { onPlatformSelect(platform) }.padding(horizontal = 16.dp, vertical = 8.dp))
                            }
                        }
                        Spacer(modifier = Modifier.height(24.dp))
                    }
                    val groupedByCategory = finalChannels.groupBy { it.category }
                    groupedByCategory.forEach { (category, itemsInCategory) ->
                        if (selectedCategory == "Tümü" || selectedCategory == category) {
                            item {
                                Text(text = category, color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
                                LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    items(itemsInCategory) { channel -> PremiumContentCard(channel = channel, onClick = { onItemClick(channel) }) }
                                }
                                Spacer(modifier = Modifier.height(24.dp))
                            }
                        }
                    }
                    if (finalChannels.isEmpty()) {
                        item { Box(modifier = Modifier.fillMaxWidth().height(200.dp), contentAlignment = Alignment.Center) { Text("Sonuç bulunamadı", color = Color.Gray) } }
                    }
                    item { Spacer(modifier = Modifier.height(40.dp)) }
                }
            }
        }
    }
}

@Composable
fun PremiumContentCard(channel: Channel, onClick: () -> Unit) {
    var isPressed by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(if (isPressed) 0.95f else 1f)
    val isVod = channel.type == ContentType.MOVIE || channel.type == ContentType.SERIES
    Box(
        modifier = Modifier.width(if (isVod) 130.dp else 160.dp).height(if (isVod) 190.dp else 100.dp).scale(scale).clip(RoundedCornerShape(8.dp)).background(Color(0xFF2F2F2F)).clickable { onClick() }
    ) {
        if (!channel.logo.isNullOrEmpty()) {
            AsyncImage(
                model = ImageRequest.Builder(LocalContext.current).data(channel.logo).crossfade(true).build(), 
                contentDescription = channel.name, 
                modifier = Modifier.fillMaxSize(), 
                contentScale = if (isVod) ContentScale.Crop else ContentScale.Fit, 
                error = painterResource(id = android.R.drawable.ic_menu_report_image)
            )
        } else {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Icon(Icons.Default.PlayCircle, contentDescription = null, tint = Color.Gray, modifier = Modifier.size(40.dp)) }
        }
        Box(modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(60.dp).background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.9f)))).padding(8.dp), contentAlignment = Alignment.BottomStart) {
            Text(text = channel.name, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
fun UsersScreen(users: List<IptvUser>, selectedUser: IptvUser?, isCheckingLinks: Boolean, checkProgress: Int, checkTotal: Int, removedCount: Int, showCheckResult: Boolean, onUserSelect: (IptvUser) -> Unit, onUserDelete: (IptvUser) -> Unit, onUserEdit: (IptvUser) -> Unit, onAddClick: () -> Unit, onQrUpload: () -> Unit, onCheckLinks: () -> Unit, onDismissResult: () -> Unit, onBack: () -> Unit) {
    val availableUsers = users.filter { it.activeConnections < it.maxConnections || !it.isActive }
    val fullUsers = users.filter { it.activeConnections >= it.maxConnections && it.isActive }
    Box(modifier = Modifier.fillMaxSize().background(Color(0xFF141414))) {
        LazyColumn(modifier = Modifier.fillMaxSize().padding(20.dp)) {
            item {
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, "Geri", tint = Color.White) }
                    Text("HESAPLAR", color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                }
                Spacer(modifier = Modifier.height(16.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Button(onClick = onAddClick, colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFE50914))) { Text("YENİ LİNK EKLE") }
                    OutlinedButton(onClick = onCheckLinks, enabled = users.isNotEmpty() && !isCheckingLinks) { Text("LİNK KONTROL") }
                }
                Spacer(modifier = Modifier.height(24.dp))
            }
            if (availableUsers.isNotEmpty()) {
                item { Text("✅ MÜSAİT HESAPLAR", color = Color(0xFF4CAF50), fontSize = 14.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(bottom = 8.dp)) }
                items(availableUsers) { user ->
                    UserCard(user = user, isSelected = selectedUser?.id == user.id, onClick = { onUserSelect(user) }, onEdit = { onUserEdit(user) }, onDelete = { onUserDelete(user) })
                    Spacer(modifier = Modifier.height(12.dp))
                }
            }
            if (fullUsers.isNotEmpty()) {
                item { Text("⚠️ LİMİTİ DOLMUŞ", color = Color(0xFFFF9800), fontSize = 14.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 8.dp, bottom = 8.dp)) }
                items(fullUsers) { user ->
                    UserCard(user = user, isSelected = selectedUser?.id == user.id, onClick = { onUserSelect(user) }, onEdit = { onUserEdit(user) }, onDelete = { onUserDelete(user) })
                    Spacer(modifier = Modifier.height(12.dp))
                }
            }
        }
        if (isCheckingLinks) {
            Box(modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.8f)), contentAlignment = Alignment.Center) {
                Column(modifier = Modifier.width(350.dp).clip(RoundedCornerShape(16.dp)).background(Color(0xFF1B263B)).padding(28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("LİNKLER VE BAĞLANTILAR TEST EDİLİYOR", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    Spacer(modifier = Modifier.height(16.dp))
                    CircularProgressIndicator(progress = { if (checkTotal > 0) checkProgress.toFloat() / checkTotal.toFloat() else 0f }, modifier = Modifier.size(56.dp))
                    Spacer(modifier = Modifier.height(16.dp))
                    Text("İlerleme: $checkProgress / $checkTotal", color = Color.White, fontSize = 13.sp)
                }
            }
        }
        if (showCheckResult) {
            AlertDialog(onDismissRequest = { onDismissResult() }, title = { Text("Kontrol Tamamlandı", color = Color.White) }, text = { Column { Text("Tüm linkler ve bağlantı limitleri kontrol edildi.", color = Color.White, fontSize = 13.sp); Spacer(Modifier.height(6.dp)); if (removedCount > 0) Text("$removedCount çalışmayan kullanıcı silindi.", color = Color.Red, fontWeight = FontWeight.Bold, fontSize = 13.sp) else Text("Tüm kullanıcılar aktif.", color = Color.Green, fontSize = 13.sp) } }, confirmButton = { Button(onClick = { onDismissResult() }) { Text("TAMAM") } }, containerColor = Color(0xFF1B263B))
        }
    }
}

@Composable
fun UserCard(user: IptvUser, isSelected: Boolean, onClick: () -> Unit, onEdit: () -> Unit, onDelete: () -> Unit) {
    val isFull = user.activeConnections >= user.maxConnections
    Box(modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Color(0xFF181818)).border(if (isSelected) 2.dp else 0.dp, if (isSelected) Color(0xFFE50914) else Color.Transparent, RoundedCornerShape(12.dp)).clickable { onClick() }.padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(modifier = Modifier.size(48.dp).clip(RoundedCornerShape(24.dp)).background(if (isFull) Color(0xFF5D4037) else Color(0xFFE50914)), contentAlignment = Alignment.Center) { Icon(Icons.Default.Person, null, tint = Color.White) }
            Spacer(modifier = Modifier.width(16.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(user.username, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                Text("Bitiş: ${user.expiryDate}", color = Color.Gray, fontSize = 12.sp)
                Text("Bağlantı: ${user.activeConnections} / ${user.maxConnections}", color = if (isFull) Color(0xFFFF9800) else Color(0xFF4CAF50), fontSize = 12.sp, fontWeight = FontWeight.Medium)
            }
            IconButton(onClick = onEdit) { Icon(Icons.Default.Edit, "Düzenle", tint = Color.Gray) }
            IconButton(onClick = onDelete) { Icon(Icons.Default.Delete, "Sil", tint = Color(0xFFE50914)) }
        }
    }
}

@Composable
fun EditUserScreen(user: IptvUser, onSave: (IptvUser) -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    var username by remember { mutableStateOf(user.username) }
    var playlistUrl by remember { mutableStateOf(user.playlistUrl) }
    var expiryDate by remember { mutableStateOf(user.expiryDate) }
    var isActive by remember { mutableStateOf(user.isActive) }
    var maxConn by remember { mutableStateOf(user.maxConnections.toString()) }
    var activeConn by remember { mutableStateOf(user.activeConnections.toString()) }
    Column(modifier = Modifier.fillMaxSize().background(Color(0xFF141414)).padding(20.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) { IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, "Geri", tint = Color.White) }; Text("KULLANICI DÜZENLE", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold) }
        Spacer(modifier = Modifier.height(16.dp))
        OutlinedTextField(value = username, onValueChange = { username = it }, label = { Text("Kullanıcı Adı") }, modifier = Modifier.fillMaxWidth())
        Spacer(modifier = Modifier.height(8.dp))
        OutlinedTextField(value = playlistUrl, onValueChange = { playlistUrl = it }, label = { Text("Playlist URL") }, modifier = Modifier.fillMaxWidth(), maxLines = 2)
        Spacer(modifier = Modifier.height(8.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager; clipboard.setPrimaryClip(ClipData.newPlainText("URL", playlistUrl)); Toast.makeText(context, "Kopyalandı", Toast.LENGTH_SHORT).show() }, modifier = Modifier.weight(1f)) { Icon(Icons.Default.ContentCopy, null, modifier = Modifier.size(16.dp)); Spacer(Modifier.width(4.dp)); Text("KOPYALA", fontSize = 11.sp) }
            Button(onClick = { val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager; val text = clipboard.primaryClip?.getItemAt(0)?.text?.toString() ?: ""; if (text.isNotEmpty()) { playlistUrl = text; Toast.makeText(context, "Yapıştırıldı", Toast.LENGTH_SHORT).show() } }, modifier = Modifier.weight(1f)) { Icon(Icons.Default.ContentPaste, null, modifier = Modifier.size(16.dp)); Spacer(Modifier.width(4.dp)); Text("YAPIŞTIR", fontSize = 11.sp) }
        }
        Spacer(modifier = Modifier.height(8.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(value = maxConn, onValueChange = { maxConn = it }, label = { Text("Max Bağlantı") }, modifier = Modifier.weight(1f))
            OutlinedTextField(value = activeConn, onValueChange = { activeConn = it }, label = { Text("Aktif Bağlantı") }, modifier = Modifier.weight(1f))
        }
        Spacer(modifier = Modifier.height(8.dp))
        OutlinedTextField(value = expiryDate, onValueChange = { expiryDate = it }, label = { Text("Bitiş Tarihi") }, modifier = Modifier.fillMaxWidth())
        Spacer(modifier = Modifier.height(8.dp))
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) { Checkbox(checked = isActive, onCheckedChange = { isActive = it }); Text("Aktif Kullanıcı", color = Color.White, fontSize = 14.sp) }
        Spacer(modifier = Modifier.height(16.dp))
        Button(onClick = { onSave(user.copy(username = username, playlistUrl = playlistUrl, expiryDate = expiryDate, isActive = isActive, maxConnections = maxConn.toIntOrNull() ?: 1, activeConnections = activeConn.toIntOrNull() ?: 0)) }, modifier = Modifier.fillMaxWidth().height(48.dp)) { Text("KAYDET", fontSize = 14.sp) }
    }
}

@Composable
fun QrUploadScreen(onLinkReceived: (String) -> Unit, onBack: () -> Unit) {
    var manualLink by remember { mutableStateOf("") }
    val qrBitmap = remember { generateQrCode("https://iptv-pro.web.app/upload") }
    Column(modifier = Modifier.fillMaxSize().background(Color(0xFF141414)).padding(20.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) { IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, "Geri", tint = Color.White) }; Text("QR İLE LİNK YÜKLE", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold) }
        Spacer(modifier = Modifier.height(24.dp))
        Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                if (qrBitmap != null) { Image(bitmap = qrBitmap.asImageBitmap(), contentDescription = "QR", modifier = Modifier.size(250.dp)) }
                else { Box(modifier = Modifier.size(250.dp).background(Color.Gray), contentAlignment = Alignment.Center) { Text("QR Oluşturulamadı", color = Color.White) } }
                Spacer(modifier = Modifier.height(16.dp))
                Text("Telefonunuzla QR kodu okutun veya aşağıya manuel girin", color = Color.Gray, fontSize = 13.sp, textAlign = TextAlign.Center)
            }
        }
        Spacer(modifier = Modifier.height(24.dp))
        OutlinedTextField(value = manualLink, onValueChange = { manualLink = it }, label = { Text("Manuel Link") }, modifier = Modifier.fillMaxWidth())
        Spacer(modifier = Modifier.height(16.dp))
        Button(onClick = { if (manualLink.isNotEmpty()) onLinkReceived(manualLink) }, modifier = Modifier.fillMaxWidth().height(48.dp), enabled = manualLink.isNotEmpty()) { Text("LİNKİ EKLE", fontSize = 14.sp) }
    }
}

@Composable
fun AddPlaylistsScreen(onStartTest: (List<String>) -> Unit, onBack: () -> Unit) {
    var inputText by remember { mutableStateOf("") }
    Column(modifier = Modifier.fillMaxSize().background(Color(0xFF141414)).padding(20.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) { IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, "Geri", tint = Color.White) }; Text("TOPLU LİNK EKLE", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold) }
        Spacer(modifier = Modifier.height(12.dp))
        Row(modifier = Modifier.fillMaxSize()) {
            Column(modifier = Modifier.weight(1f)) {
                Text("M3U/Xtream linklerini yapıştır. Her satır bir link.", color = Color.Gray, fontSize = 12.sp)
                Spacer(modifier = Modifier.height(10.dp))
                OutlinedTextField(value = inputText, onValueChange = { inputText = it }, label = { Text("Linkler") }, modifier = Modifier.fillMaxWidth().height(180.dp))
            }
            Spacer(modifier = Modifier.width(16.dp))
            Column(modifier = Modifier.width(200.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("Nasıl çalışır?", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                Spacer(modifier = Modifier.height(8.dp))
                Text("1. Linkleri yapıştır", color = Color.Gray, fontSize = 11.sp)
                Text("2. TEST ET VE EKLE bas", color = Color.Gray, fontSize = 11.sp)
                Text("3. Sistem linki ve limitleri test eder", color = Color.Gray, fontSize = 11.sp)
                Text("4. Çalışanlar otomatik eklenir", color = Color.Gray, fontSize = 11.sp)
                Spacer(modifier = Modifier.height(16.dp))
                Button(onClick = { if (inputText.isNotEmpty()) onStartTest(inputText.split("\n").filter { it.isNotBlank() }) }, modifier = Modifier.fillMaxWidth().height(48.dp)) { Text("TEST ET VE EKLE", fontSize = 12.sp) }
            }
        }
    }
}

@Composable
fun TestingScreen(progress: Int, total: Int, working: Int) {
    Box(modifier = Modifier.fillMaxSize().background(Color(0xFF141414)), contentAlignment = Alignment.Center) {
        Column(modifier = Modifier.width(350.dp).clip(RoundedCornerShape(16.dp)).background(Color(0xFF1B263B)).padding(28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text("LİNKLER TEST EDİLİYOR", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            Spacer(modifier = Modifier.height(16.dp))
            CircularProgressIndicator(progress = { if (total > 0) progress.toFloat() / total.toFloat() else 0f }, modifier = Modifier.size(56.dp))
            Spacer(modifier = Modifier.height(16.dp))
            Text("İlerleme: $progress / $total", color = Color.White, fontSize = 13.sp)
            Text("Çalışan Link: $working", color = Color.Green, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
fun SeriesBrowserScreen(seriesGrouped: Map<String, Map<String, List<Channel>>>, selectedPlatform: String, selectedSeriesTitle: String?, selectedSeasonNumber: Int?, isLoading: Boolean, user: IptvUser?, onPlatformSelect: (String) -> Unit, onSeriesSelect: (String) -> Unit, onSeasonSelect: (Int) -> Unit, onEpisodeClick: (Channel) -> Unit, onBack: () -> Unit, onChangeUser: () -> Unit) {
    var searchQuery by remember { mutableStateOf("") }
    val platforms = listOf("Tümü") + seriesGrouped.keys.sorted()
    val allChannelsForPlatform = if (selectedPlatform == "Tümü") { seriesGrouped.values.flatMap { it.values.flatten() } } else { seriesGrouped[selectedPlatform]?.values?.flatten() ?: emptyList() }
    val filteredChannels = if (searchQuery.isBlank()) { allChannelsForPlatform } else { allChannelsForPlatform.filter { parseSeriesName(it.name).title.contains(searchQuery, ignoreCase = true) } }
    val currentTitle = when { selectedSeasonNumber != null -> "Sezon $selectedSeasonNumber"; selectedSeriesTitle != null -> selectedSeriesTitle; else -> "DİZİLER" }

    Column(modifier = Modifier.fillMaxSize().background(Color(0xFF141414))) {
        Row(modifier = Modifier.fillMaxWidth().background(Color(0xFF181818)).padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, "Geri", tint = Color.White) }
            Text(text = currentTitle, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(modifier = Modifier.weight(1f))
            Text(if (user != null) "Kullanıcı: ${user.username}" else "Kullanıcı yok", color = Color.Gray, fontSize = 12.sp)
            Spacer(modifier = Modifier.width(10.dp))
            TextButton(onClick = onChangeUser) { Text("DEĞİŞTİR", color = Color(0xFFE50914), fontSize = 10.sp) }
        }
        if (selectedSeriesTitle == null && selectedSeasonNumber == null) {
            OutlinedTextField(value = searchQuery, onValueChange = { searchQuery = it }, placeholder = { Text("Dizi adı ara...", fontSize = 12.sp) }, leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, tint = Color.Gray, modifier = Modifier.size(20.dp)) }, modifier = Modifier.fillMaxWidth().padding(12.dp).height(48.dp), shape = RoundedCornerShape(24.dp), colors = OutlinedTextFieldDefaults.colors(unfocusedBorderColor = Color.Gray, focusedBorderColor = Color(0xFFE50914)))
            LazyRow(contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) { 
                items(platforms) { platform -> 
                    val sel = platform == selectedPlatform
                    Box(modifier = Modifier.clip(RoundedCornerShape(16.dp)).background(if (sel) Color(0xFFE50914) else Color(0xFF181818)).clickable { onPlatformSelect(platform) }.padding(horizontal = 14.dp, vertical = 8.dp)) { Text(platform, color = if (sel) Color.White else Color.Gray, fontSize = 11.sp) } 
                } 
            }
        }
        if (user == null) { Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Column(horizontalAlignment = Alignment.CenterHorizontally) { Icon(Icons.Default.Person, null, tint = Color.Gray, modifier = Modifier.size(48.dp)); Spacer(Modifier.height(12.dp)); Text("Önce kullanıcı ekleyin", color = Color.Gray, fontSize = 14.sp); Spacer(Modifier.height(12.dp)); Button(onClick = onChangeUser) { Text("KULLANICI EKLE") } } } }
        else if (isLoading) { Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Column(horizontalAlignment = Alignment.CenterHorizontally) { CircularProgressIndicator(modifier = Modifier.size(48.dp)); Spacer(Modifier.height(12.dp)); Text("Yükleniyor...", color = Color.White, fontSize = 14.sp) } } }
        else {
            when {
                selectedSeriesTitle == null -> { 
                    val seriesTitles = filteredChannels.groupBy { parseSeriesName(it.name).title }
                    LazyVerticalGrid(columns = GridCells.Fixed(3), modifier = Modifier.fillMaxSize().padding(10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { 
                        items(seriesTitles.keys.toList()) { title ->
                            val firstChannel = seriesTitles[title]?.firstOrNull()
                            SeriesCard(title = title, poster = firstChannel?.logo, episodeCount = seriesTitles[title]?.size ?: 0, onClick = { onSeriesSelect(title) })
                        }
                    } 
                }
                selectedSeasonNumber == null -> { 
                    val seasonsMap = filteredChannels.groupBy { parseSeriesName(it.name).season }
                    LazyVerticalGrid(columns = GridCells.Fixed(3), modifier = Modifier.fillMaxSize().padding(10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { 
                        items(seasonsMap.keys.sorted()) { season -> SeasonCard(season = season, episodeCount = seasonsMap[season]?.size ?: 0, onClick = { onSeasonSelect(season) }) } 
                    } 
                }
                else -> { 
                    val episodes = filteredChannels.filter { parseSeriesName(it.name).season == selectedSeasonNumber }
                    LazyVerticalGrid(columns = GridCells.Fixed(3), modifier = Modifier.fillMaxSize().padding(10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { 
                        items(episodes) { episode -> EpisodeCard(episode = episode, onClick = { onEpisodeClick(episode) }) } 
                    } 
                }
            }
        }
    }
}

@Composable
fun SeriesCard(title: String, poster: String?, episodeCount: Int, onClick: () -> Unit) {
    Box(modifier = Modifier.height(140.dp).clip(RoundedCornerShape(10.dp)).background(Color(0xFF2F2F2F)).clickable { onClick() }.focusable(), contentAlignment = Alignment.Center) {
        if (!poster.isNullOrEmpty()) {
            AsyncImage(model = ImageRequest.Builder(LocalContext.current).data(poster).crossfade(true).build(), contentDescription = title, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop, error = painterResource(id = android.R.drawable.ic_menu_report_image))
            Box(modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Color.Black.copy(alpha = 0.7f)).padding(4.dp)) { Column { Text(title, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis); Text("$episodeCount bölüm", color = Color.Gray, fontSize = 9.sp) } }
        } else { Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(6.dp)) { Icon(Icons.Default.ThumbUp, null, tint = Color(0xFF9C27B0), modifier = Modifier.size(32.dp)); Spacer(Modifier.height(4.dp)); Text(title, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center); Text("$episodeCount bölüm", color = Color.Gray, fontSize = 9.sp) } }
    }
}

@Composable
fun SeasonCard(season: Int, episodeCount: Int, onClick: () -> Unit) {
    Box(modifier = Modifier.height(100.dp).clip(RoundedCornerShape(10.dp)).background(Color(0xFF181818)).clickable { onClick() }.focusable().padding(10.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) { Icon(Icons.Default.List, null, tint = Color(0xFFE50914), modifier = Modifier.size(28.dp)); Spacer(Modifier.height(4.dp)); Text("Sezon $season", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold); Text("$episodeCount bölüm", color = Color.Gray, fontSize = 10.sp) }
    }
}

@Composable
fun EpisodeCard(episode: Channel, onClick: (Channel) -> Unit) {
    val info = parseSeriesName(episode.name)
    Box(modifier = Modifier.height(90.dp).clip(RoundedCornerShape(10.dp)).background(Color(0xFF2F2F2F)).clickable { onClick(episode) }.focusable().padding(8.dp), contentAlignment = Alignment.Center) {
        Row(verticalAlignment = Alignment.CenterVertically) { Icon(Icons.Default.PlayArrow, null, tint = Color(0xFFE50914), modifier = Modifier.size(28.dp)); Spacer(Modifier.width(6.dp)); Column(modifier = Modifier.weight(1f)) { Text(info.episodeLabel.ifEmpty { episode.name }, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis) } }
    }
}

@Composable
fun PlayerScreen(exoPlayer: ExoPlayer, channelName: String, onBackClick: () -> Unit) {
    var showSettings by remember { mutableStateOf(false) }
    var volume by remember { mutableStateOf(exoPlayer.volume) }
    LaunchedEffect(volume) { exoPlayer.volume = volume }
    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(modifier = Modifier.fillMaxSize(), factory = { ctx -> 
            PlayerView(ctx).apply { 
                player = exoPlayer
                useController = true
                // DÜZELTME: RESIZE_MODE_FIT kullanılarak görüntünün orijinal en-boy oranı korunur, stretching (uzama) olmaz.
                resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT 
            } 
        })
        Row(modifier = Modifier.align(Alignment.TopStart).fillMaxWidth().background(Color.Black.copy(alpha = 0.5f)).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBackClick) { Icon(Icons.Default.ArrowBack, "Geri", tint = Color.White) }
            Text(channelName, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            IconButton(onClick = { showSettings = !showSettings }) { Icon(Icons.Default.Settings, "Ayarlar", tint = Color.White) }
        }
        if (showSettings) {
            Column(modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 80.dp).clip(RoundedCornerShape(12.dp)).background(Color.Black.copy(alpha = 0.85f)).padding(16.dp).width(300.dp)) {
                Text("Ses Seviyesi", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                Slider(value = volume, onValueChange = { volume = it }, valueRange = 0f..1f, colors = SliderDefaults.colors(thumbColor = Color(0xFFE50914), activeTrackColor = Color(0xFFE50914)))
                Spacer(modifier = Modifier.height(12.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.HighQuality, null, tint = Color.White, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Çözünürlük: Otomatik (En İyi)", color = Color.White, fontSize = 13.sp)
                }
            }
        }
    }
}

@Composable
fun SettingsScreen(user: IptvUser?, channels: List<Channel>, onToggleCategory: (String) -> Unit, onClearAll: () -> Unit, onBack: () -> Unit) {
    val allCategories = channels.map { it.category }.distinct().sorted()
    Column(modifier = Modifier.fillMaxSize().background(Color(0xFF141414)).padding(20.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) { IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, "Geri", tint = Color.White) }; Text("AYARLAR", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold) }
        Spacer(modifier = Modifier.height(16.dp))
        if (user != null && allCategories.isNotEmpty()) {
            Text("Kategori Gizleme (${user.username})", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(bottom = 8.dp))
            Box(modifier = Modifier.fillMaxWidth().height(200.dp).clip(RoundedCornerShape(12.dp)).background(Color(0xFF181818)).padding(12.dp)) {
                LazyColumn {
                    items(allCategories) { cat ->
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 4.dp).clickable { onToggleCategory(cat) }) {
                            Checkbox(checked = user.hiddenCategories.contains(cat), onCheckedChange = { onToggleCategory(cat) })
                            Text(cat, color = Color.White, fontSize = 13.sp)
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(16.dp))
        } else {
            Box(modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Color(0xFF181818)).padding(14.dp)) { Text("Kategori gizlemek için önce bir kullanıcı seçin ve içerik yükleyin.", color = Color.Gray, fontSize = 12.sp) }
            Spacer(modifier = Modifier.height(16.dp))
        }
        Box(modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Color(0xFF181818)).padding(14.dp)) { Column { Text("Uygulama Bilgisi", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold); Spacer(Modifier.height(4.dp)); Text("IPTV Pro v6.0 (Final Premium)", color = Color.Gray, fontSize = 12.sp); Text("Netflix tarzı arayüz, Xtream API entegrasyonu", color = Color.Gray, fontSize = 10.sp) } }
        Spacer(modifier = Modifier.height(10.dp))
        Box(modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Color(0xFF181818)).padding(14.dp)) { Column { Text("Tehlikeli Bölge", color = Color(0xFFE50914), fontSize = 14.sp, fontWeight = FontWeight.Bold); Spacer(Modifier.height(4.dp)); Text("Tüm verileri kalıcı olarak siler.", color = Color.Gray, fontSize = 10.sp); Spacer(Modifier.height(8.dp)); Button(onClick = onClearAll, colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFE50914))) { Text("TÜM KULLANICILARI SİL", color = Color.White, fontSize = 11.sp) } } }
    }
}

fun getCurrentDateTime(): String = SimpleDateFormat("dd MMMM yyyy EEEE • HH:mm", Locale("tr")).format(Date())

// DÜZELTME: Gelişmiş dizi isim ayrıştırma motoru
fun parseSeriesName(name: String): SeriesInfo {
    // Format 1: Name S01E05 veya Name.S01E05
    var match = Regex("(.+?)[\\s\\._-]+[Ss](\\d{1,2})[\\s\\._-]*[Ee](\\d{1,3})").find(name)
    if (match != null) {
        return SeriesInfo(match.groupValues[1].trim(), match.groupValues[2].toInt(), "Bölüm ${match.groupValues[3].padStart(2, '0')}")
    }
    // Format 2: Name Season 1 Episode 5 veya Name Sezon 1 Bölüm 5
    match = Regex("(.+?)[\\s\\._-]+(?:Season|Sezon)[\\s\\._-]+(\\d{1,2})[\\s\\._-]+(?:Episode|Bölüm)[\\s\\._-]+(\\d{1,3})", RegexOption.IGNORE_CASE).find(name)
    if (match != null) {
        return SeriesInfo(match.groupValues[1].trim(), match.groupValues[2].toInt(), "Bölüm ${match.groupValues[3].padStart(2, '0')}")
    }
    // Format 3: Sadece "Sezon X" geçiyorsa
    match = Regex("(.+?)[\\s\\._-]+(?:Season|Sezon)[\\s\\._-]+(\\d{1,2})", RegexOption.IGNORE_CASE).find(name)
    if (match != null) {
        return SeriesInfo(match.groupValues[1].trim(), match.groupValues[2].toInt(), name.substringAfter(match.value).trim().ifEmpty { "Bölüm 01" })
    }
    return SeriesInfo(name.trim(), 1, "Bölüm 01")
}

// DÜZELTME: Xtream Codes API entegrasyonu ile gerçek bağlantı limiti çekme
suspend fun testPlaylistUrl(url: String): LinkTestResult {
    var isValid = false
    var maxConn = 1
    var activeConn = 0
    
    withContext(Dispatchers.IO) {
        try {
            val connection = URL(url).openConnection() as HttpURLConnection
            connection.connectTimeout = 5000
            connection.readTimeout = 5000
            connection.requestMethod = "GET"
            if (connection.responseCode == HttpURLConnection.HTTP_OK) {
                val content = connection.inputStream.bufferedReader().use { it.readText() }
                isValid = content.contains("#EXTINF") || content.contains("m3u")
            }
            
            // Eğer link geçerliyse, Xtream Codes formatında mı kontrol et ve kullanıcı bilgilerini çek
            if (isValid) {
                val xtreamRegex = Regex("(?:http|https)://([^/]+).*?username=([^&]+).*?password=([^&]+)")
                val match = xtreamRegex.find(url)
                if (match != null) {
                    val domain = match.groupValues[1]
                    val user = match.groupValues[2]
                    val pass = match.groupValues[3]
                    try {
                        val apiUrl = "http://$domain/player_api.php?username=$user&password=$pass"
                        val apiConn = URL(apiUrl).openConnection() as HttpURLConnection
                        apiConn.connectTimeout = 5000
                        apiConn.readTimeout = 5000
                        if (apiConn.responseCode == HttpURLConnection.HTTP_OK) {
                            val response = apiConn.inputStream.bufferedReader().use { it.readText() }
                            val json = JSONObject(response)
                            if (json.has("user_info")) {
                                val userInfo = json.getJSONObject("user_info")
                                maxConn = userInfo.optInt("max_connections", 1)
                                activeConn = userInfo.optInt("active_cons", 0)
                            }
                        }
                    } catch (e: Exception) { 
                        // Sadece düz M3U linki olabilir, sorun değil, varsayılan 1/0 kalır.
                    }
                }
            }
        } catch (e: Exception) { }
    }
    return LinkTestResult(isValid, maxConn, activeConn)
}

fun generateRandomFutureDate(): String = SimpleDateFormat("dd.MM.yyyy", Locale.getDefault()).format(Calendar.getInstance().apply { add(Calendar.MONTH, (1..12).random()) }.time)

fun parseM3uPlaylist(url: String): List<Channel> {
    val channels = mutableListOf<Channel>()
    val lines = URL(url).readText().split("\n")
    var currentName = "Kanal"; var currentCategory = "Genel"; var currentLogo: String? = null
    for (line in lines) {
        if (line.startsWith("#EXTINF:")) {
            currentCategory = Regex("group-title=\"([^\"]*)\"").find(line)?.groupValues?.get(1) ?: "Genel"
            currentLogo = Regex("tvg-logo=\"([^\"]*)\"").find(line)?.groupValues?.get(1)
            val parts = line.split(",")
            if (parts.size > 1) currentName = parts.last().trim()
        } else if (line.trim().isNotEmpty() && !line.startsWith("#")) {
            val streamUrl = line.trim()
            val type = if (streamUrl.contains("/movie/", true) || currentCategory.lowercase().contains("movie") || currentCategory.lowercase().contains("film") || currentCategory.lowercase().contains("vod")) ContentType.MOVIE
                       else if (streamUrl.contains("/series/", true) || currentCategory.lowercase().contains("series") || currentCategory.lowercase().contains("dizi")) ContentType.SERIES
                       else ContentType.LIVE
            val platform = when {
                currentCategory.lowercase().contains("netflix") -> "Netflix"
                currentCategory.lowercase().contains("disney") -> "Disney+"
                currentCategory.lowercase().contains("amazon") || currentCategory.lowercase().contains("prime") -> "Amazon Prime"
                currentCategory.lowercase().contains("blu") -> "BluTV"
                currentCategory.lowercase().contains("exxen") -> "Exxen"
                currentCategory.lowercase().contains("bein") -> "beIN Connect"
                currentCategory.lowercase().contains("tabii") -> "Tabii"
                currentCategory.lowercase().contains("gain") -> "Gain"
                else -> "Genel"
            }
            channels.add(Channel(currentName, streamUrl, currentLogo, currentCategory, type, platform))
        }
    }
    return channels
}

fun generateQrCode(content: String): Bitmap? {
    return try {
        val hints = mutableMapOf<EncodeHintType, Any>()
        hints[EncodeHintType.MARGIN] = 1
        val bitMatrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, 500, 500, hints)
        val width = bitMatrix.width; val height = bitMatrix.height
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.RGB_565)
        for (x in 0 until width) { for (y in 0 until height) { bitmap.setPixel(x, y, if (bitMatrix[x, y]) android.graphics.Color.BLACK else android.graphics.Color.WHITE) } }
        bitmap
    } catch (e: Exception) { null }
}
