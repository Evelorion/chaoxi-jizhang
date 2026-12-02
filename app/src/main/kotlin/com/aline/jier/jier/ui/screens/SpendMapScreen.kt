package com.aline.jier.jier.ui.screens

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.BitmapDrawable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.AddLocationAlt
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.GpsFixed
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Place
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.aline.jier.jier.engine.LocationEngine
import com.aline.jier.jier.model.Currencies
import com.aline.jier.jier.model.FavoriteLocation
import com.aline.jier.jier.model.LedgerBook
import com.aline.jier.jier.model.LocationTrackingMode
import com.aline.jier.jier.ui.components.ChaoxiCard
import com.aline.jier.jier.ui.components.GroupedList
import com.aline.jier.jier.ui.components.GroupedRow
import com.aline.jier.jier.ui.components.ListItemPosition
import com.aline.jier.jier.ui.components.SectionHeader
import com.aline.jier.jier.ui.theme.LocalMaskAmounts
import com.aline.jier.jier.ui.theme.isAppInDarkTheme
import com.aline.jier.jier.ui.theme.tabular
import kotlinx.coroutines.launch
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.CustomZoomButtonsController
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polyline
import org.osmdroid.views.overlay.TilesOverlay
import java.io.File
import java.util.UUID

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SpendMapScreen(
    book: LedgerBook,
    locationEngine: LocationEngine,
    onBack: () -> Unit,
    onUpdateMode: (LocationTrackingMode) -> Unit,
    onToggleAutoRecord: (Boolean) -> Unit,
    onUpsertFavorite: (FavoriteLocation) -> Unit,
    onDeleteFavorite: (String) -> Unit,
) {
    val masked = LocalMaskAmounts.current
    val isDark = isAppInDarkTheme()
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    var mapTab by rememberSaveable { mutableIntStateOf(0) } // 0 = clusters, 1 = trajectory
    var selectedClusterIdx by remember { mutableIntStateOf(-1) }
    var showModeSheet by remember { mutableStateOf(false) }
    var showAddFavSheet by remember { mutableStateOf(false) }
    var locatingMap by remember { mutableStateOf(false) }
    var mapStatusHint by remember { mutableStateOf<String?>(null) }
    var mapViewRef by remember { mutableStateOf<MapView?>(null) }

    val locatedEntries = remember(book.entries) {
        book.entries.filter { it.latitude != null && it.longitude != null }.sortedBy { it.occurredAt }
    }
    val clusters = remember(locatedEntries) {
        LocationEngine.clusterEntries(locatedEntries, radiusMeters = 150.0)
    }
    val totalLocatedSpend = remember(clusters) { clusters.sumOf { it.totalCny }.coerceAtLeast(1.0) }

    val primaryColorInt = MaterialTheme.colorScheme.primary.toArgb()
    val onPrimaryColorInt = MaterialTheme.colorScheme.onPrimary.toArgb()
    val tertiaryColorInt = MaterialTheme.colorScheme.tertiary.toArgb()

    val defaultCenter = remember(locatedEntries, book.favoriteLocations) {
        locatedEntries.lastOrNull()?.let { GeoPoint(it.latitude!!, it.longitude!!) }
            ?: book.favoriteLocations.firstOrNull()?.let { GeoPoint(it.latitude, it.longitude) }
            ?: GeoPoint(22.3193, 114.1694)
    }

    fun focusMapOn(lat: Double, lon: Double, zoom: Double = 15.2) {
        mapViewRef?.let { mv ->
            mv.controller.animateTo(GeoPoint(lat, lon), zoom, 450L)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        // Top Interactive Map Stage (never fights vertical LazyColumn gestures)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(336.dp),
        ) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    runCatching {
                        val cfg = Configuration.getInstance()
                        cfg.userAgentValue = ctx.packageName
                        val base = File(ctx.cacheDir, "osmdroid").apply { mkdirs() }
                        val tiles = File(base, "tiles").apply { mkdirs() }
                        cfg.osmdroidBasePath = base
                        cfg.osmdroidTileCache = tiles
                    }
                    MapView(ctx).apply {
                        setTileSource(TileSourceFactory.MAPNIK)
                        setMultiTouchControls(true)
                        zoomController.setVisibility(CustomZoomButtonsController.Visibility.NEVER)
                        controller.setZoom(13.5)
                        controller.setCenter(defaultCenter)
                        mapViewRef = this
                    }
                },
                update = { mapView ->
                    mapViewRef = mapView
                    mapView.overlayManager.tilesOverlay.setColorFilter(
                        if (isDark) TilesOverlay.INVERT_COLORS else null,
                    )
                    mapView.overlays.clear()

                    if (mapTab == 0) {
                        clusters.forEachIndexed { idx, cluster ->
                            val selected = idx == selectedClusterIdx
                            val pinDrawable = createCirclePinDrawable(
                                resources = context.resources,
                                fillColor = if (selected) tertiaryColorInt else primaryColorInt,
                                ringColor = onPrimaryColorInt,
                                radiusPx = if (selected) 24 else 18,
                            )
                            val marker = Marker(mapView).apply {
                                position = GeoPoint(cluster.centerLat, cluster.centerLon)
                                setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                                icon = pinDrawable
                                title = "${cluster.label} (${cluster.entries.size} 笔)"
                                snippet = Currencies.cny.format(cluster.totalCny, masked = masked)
                                setOnMarkerClickListener { m, _ ->
                                    selectedClusterIdx = idx
                                    m.showInfoWindow()
                                    true
                                }
                            }
                            mapView.overlays.add(marker)
                        }
                    } else {
                        val pts = locatedEntries.map { GeoPoint(it.latitude!!, it.longitude!!) }
                        if (pts.size >= 2) {
                            val line = Polyline().apply {
                                setPoints(pts)
                                outlinePaint.color = primaryColorInt
                                outlinePaint.strokeWidth = 9f
                                outlinePaint.strokeCap = Paint.Cap.ROUND
                                outlinePaint.strokeJoin = Paint.Join.ROUND
                            }
                            mapView.overlays.add(line)
                        }
                        locatedEntries.forEachIndexed { idx, e ->
                            val marker = Marker(mapView).apply {
                                position = GeoPoint(e.latitude!!, e.longitude!!)
                                setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                                icon = createCirclePinDrawable(
                                    resources = context.resources,
                                    fillColor = primaryColorInt,
                                    ringColor = onPrimaryColorInt,
                                    radiusPx = 14,
                                )
                                title = "${idx + 1}. ${e.title.ifBlank { e.merchant }}"
                                snippet = Currencies.of(e.currency).format(e.amount, masked = masked)
                            }
                            mapView.overlays.add(marker)
                        }
                    }

                    // Show favorite locations as subtle secondary dots
                    book.favoriteLocations.forEach { fav ->
                        val favMarker = Marker(mapView).apply {
                            position = GeoPoint(fav.latitude, fav.longitude)
                            setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                            icon = createCirclePinDrawable(
                                resources = context.resources,
                                fillColor = tertiaryColorInt,
                                ringColor = onPrimaryColorInt,
                                radiusPx = 13,
                            )
                            title = "常用地 · ${fav.name}"
                            snippet = fav.address
                        }
                        mapView.overlays.add(favMarker)
                    }
                    mapView.invalidate()
                },
            )

            // Floating Top Bar (Back · Mode Pill Switcher · Add Favorite)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Surface(
                    onClick = onBack,
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerLowest.copy(alpha = 0.94f),
                    shadowElevation = 4.dp,
                    modifier = Modifier.size(40.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "返回",
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }

                // Compact Floating Pill Switcher
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerLowest.copy(alpha = 0.94f),
                    shadowElevation = 4.dp,
                ) {
                    Row(
                        modifier = Modifier.padding(4.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        MapModePill(
                            label = "热点 (${clusters.size})",
                            selected = mapTab == 0,
                            onClick = { mapTab = 0 },
                        )
                        MapModePill(
                            label = "轨迹 (${locatedEntries.size})",
                            selected = mapTab == 1,
                            onClick = { mapTab = 1 },
                        )
                    }
                }

                Surface(
                    onClick = { showAddFavSheet = true },
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerLowest.copy(alpha = 0.94f),
                    shadowElevation = 4.dp,
                    modifier = Modifier.size(40.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            Icons.Default.AddLocationAlt,
                            contentDescription = "添加常用地点",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }

            // Bottom Floating Overlay Row (Metric Pill + My Location FAB)
            Row(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(start = 14.dp, end = 14.dp, bottom = 26.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerLowest.copy(alpha = 0.94f),
                    shadowElevation = 4.dp,
                ) {
                    Text(
                        text = mapStatusHint ?: if (locatedEntries.isEmpty()) {
                            "消费地图 · 暂无定位记录"
                        } else {
                            "${locatedEntries.size} 笔带坐标 · ${clusters.size} 个常去地点"
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                    )
                }

                Surface(
                    onClick = {
                        if (!locatingMap) {
                            locatingMap = true
                            scope.launch {
                                val resolved = locationEngine.resolveCurrentLocation(
                                    mode = if (locationEngine.hasLocationPermission()) {
                                        LocationTrackingMode.backgroundPrecise
                                    } else {
                                        LocationTrackingMode.ipRough
                                    },
                                    favorites = book.favoriteLocations,
                                )
                                locatingMap = false
                                if (resolved?.latitude != null && resolved.longitude != null) {
                                    focusMapOn(resolved.latitude, resolved.longitude, zoom = 14.8)
                                    mapStatusHint = "已定位：${resolved.label}"
                                } else {
                                    focusMapOn(defaultCenter.latitude, defaultCenter.longitude, zoom = 13.5)
                                    mapStatusHint = "请授予位置权限以获取精确定位"
                                }
                            }
                        }
                    },
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerLowest.copy(alpha = 0.96f),
                    shadowElevation = 4.dp,
                    modifier = Modifier.size(42.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        if (locatingMap) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(
                                Icons.Default.MyLocation,
                                contentDescription = "定位到当前位置",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                }
            }
        }

        // Clean Google Maps-style Overlapping Deck
        Surface(
            modifier = Modifier.fillMaxSize(),
            shape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp),
            color = MaterialTheme.colorScheme.background,
            shadowElevation = 8.dp,
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 10.dp, bottom = 4.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier = Modifier
                            .width(36.dp)
                            .height(4.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)),
                    )
                }

                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 36.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    // Compact Location Controls
                    item {
                        GroupedList {
                            GroupedRow(
                                position = ListItemPosition.Top,
                                onClick = { onToggleAutoRecord(!book.settings.autoRecordLocation) },
                            ) {
                                Icon(
                                    Icons.Default.LocationOn,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("记账自动补全位置", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                                    Text(
                                        "自动/手动记账时静默关联当前消费地",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                Switch(
                                    checked = book.settings.autoRecordLocation,
                                    onCheckedChange = onToggleAutoRecord,
                                )
                            }
                            GroupedRow(
                                position = ListItemPosition.Bottom,
                                onClick = { showModeSheet = true },
                            ) {
                                Icon(
                                    Icons.Default.GpsFixed,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("定位采集策略", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                                    Text(
                                        "${book.settings.locationMode.label} · ${book.settings.locationMode.description}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Icon(
                                    Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }

                    // Ranked Locations
                    item {
                        SectionHeader(
                            title = "地点消费排行",
                            actionLabel = if (selectedClusterIdx >= 0) "重置视角" else null,
                            onAction = if (selectedClusterIdx >= 0) {
                                {
                                    selectedClusterIdx = -1
                                    focusMapOn(defaultCenter.latitude, defaultCenter.longitude, zoom = 13.5)
                                }
                            } else null,
                        )
                        Spacer(Modifier.height(8.dp))
                        if (clusters.isEmpty()) {
                            ChaoxiCard {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(42.dp)
                                            .clip(CircleShape)
                                            .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f)),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(
                                            Icons.Default.Place,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                        )
                                    }
                                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text("还没有带坐标的账单", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                                        Text(
                                            "开启上方「记账自动补全位置」后，新记账会按商圈聚合在这里（点击地图可缩放浏览）。",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                        } else {
                            GroupedList {
                                clusters.forEachIndexed { idx, c ->
                                    val share = (c.totalCny / totalLocatedSpend).toFloat().coerceIn(0f, 1f)
                                    val selected = idx == selectedClusterIdx
                                    GroupedRow(
                                        position = ListItemPosition.from(idx, clusters.size),
                                        containerColor = if (selected) {
                                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
                                        } else {
                                            MaterialTheme.colorScheme.surfaceContainerLow
                                        },
                                        onClick = {
                                            selectedClusterIdx = idx
                                            focusMapOn(c.centerLat, c.centerLon, zoom = 15.6)
                                        },
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(28.dp)
                                                .clip(CircleShape)
                                                .background(
                                                    if (idx == 0 || selected) MaterialTheme.colorScheme.primary
                                                    else MaterialTheme.colorScheme.surfaceContainerHigh,
                                                ),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Text(
                                                text = "${idx + 1}",
                                                style = MaterialTheme.typography.labelMedium,
                                                fontWeight = FontWeight.Bold,
                                                color = if (idx == 0 || selected) MaterialTheme.colorScheme.onPrimary
                                                else MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                Text(
                                                    c.label,
                                                    style = MaterialTheme.typography.bodyLarge,
                                                    fontWeight = FontWeight.Medium,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.weight(1f),
                                                )
                                                Spacer(Modifier.width(8.dp))
                                                Text(
                                                    Currencies.cny.format(c.totalCny, masked = masked),
                                                    style = MaterialTheme.typography.titleSmall.tabular(),
                                                    fontWeight = FontWeight.Bold,
                                                )
                                            }
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            ) {
                                                LinearProgressIndicator(
                                                    progress = { share },
                                                    modifier = Modifier
                                                        .weight(1f)
                                                        .height(4.dp)
                                                        .clip(CircleShape),
                                                    color = MaterialTheme.colorScheme.primary,
                                                    trackColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                                    strokeCap = StrokeCap.Round,
                                                )
                                                Text(
                                                    "${c.entries.size} 笔",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Favorite Locations
                    item {
                        SectionHeader(
                            title = "常用地点（200 米自动匹配）",
                            actionLabel = "+ 新增",
                            onAction = { showAddFavSheet = true },
                        )
                        Spacer(Modifier.height(8.dp))
                        if (book.favoriteLocations.isEmpty()) {
                            ChaoxiCard(onClick = { showAddFavSheet = true }) {
                                Text(
                                    "添加公司、住宅或常去商圈坐标，下次附近消费会自动识别并标注该地点名。",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        } else {
                            GroupedList {
                                book.favoriteLocations.forEachIndexed { idx, fav ->
                                    GroupedRow(
                                        position = ListItemPosition.from(idx, book.favoriteLocations.size),
                                        onClick = { focusMapOn(fav.latitude, fav.longitude, zoom = 15.8) },
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(34.dp)
                                                .clip(CircleShape)
                                                .background(MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.65f)),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Icon(
                                                Icons.Default.Place,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.tertiary,
                                                modifier = Modifier.size(18.dp),
                                            )
                                        }
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(fav.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                                            Text(
                                                fav.address.ifBlank { "${"%.4f".format(fav.latitude)}, ${"%.4f".format(fav.longitude)}" },
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                        IconButton(onClick = { onDeleteFavorite(fav.id) }) {
                                            Icon(
                                                Icons.Default.DeleteOutline,
                                                contentDescription = "删除",
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showModeSheet) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { showModeSheet = false },
            sheetState = sheetState,
            containerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("选择定位采集策略", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(4.dp))
                GroupedList {
                    LocationTrackingMode.entries.forEachIndexed { idx, mode ->
                        val selected = book.settings.locationMode == mode
                        GroupedRow(
                            position = ListItemPosition.from(idx, LocationTrackingMode.entries.size),
                            onClick = {
                                onUpdateMode(mode)
                                showModeSheet = false
                            },
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(mode.label, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                                Text(mode.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            RadioButton(selected = selected, onClick = {
                                onUpdateMode(mode)
                                showModeSheet = false
                            })
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
            }
        }
    }

    if (showAddFavSheet) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        var name by remember { mutableStateOf("") }
        var address by remember { mutableStateOf("") }
        var lat by remember { mutableStateOf(defaultCenter.latitude) }
        var lon by remember { mutableStateOf(defaultCenter.longitude) }
        var resolvingGps by remember { mutableStateOf(false) }

        ModalBottomSheet(
            onDismissRequest = { showAddFavSheet = false },
            sheetState = sheetState,
            containerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("添加常用地点", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)

                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("公司", "家", "常去商圈", "健身房").forEach { preset ->
                        FilterChip(
                            selected = name == preset,
                            onClick = { name = preset },
                            label = { Text(preset) },
                        )
                    }
                }

                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("地点名称") },
                    placeholder = { Text("如：中银大厦 / 楼下茶餐厅") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = address,
                    onValueChange = { address = it },
                    label = { Text("详细地址 / 备注") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                FilledTonalButton(
                    onClick = {
                        if (!resolvingGps) {
                            resolvingGps = true
                            scope.launch {
                                val loc = locationEngine.resolveCurrentLocation(
                                    LocationTrackingMode.backgroundPrecise,
                                    emptyList(),
                                )
                                resolvingGps = false
                                if (loc != null) {
                                    if (address.isBlank()) address = loc.label
                                    loc.latitude?.let { lat = it }
                                    loc.longitude?.let { lon = it }
                                }
                            }
                        }
                    },
                    shape = CircleShape,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    if (resolvingGps) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(Icons.Default.MyLocation, contentDescription = null, modifier = Modifier.size(16.dp))
                    }
                    Spacer(Modifier.size(6.dp))
                    Text("自动填入当前位置 (${"%.4f".format(lat)}, ${"%.4f".format(lon)})")
                }

                Button(
                    onClick = {
                        onUpsertFavorite(
                            FavoriteLocation(
                                id = UUID.randomUUID().toString(),
                                name = name.ifBlank { "常用地点" },
                                address = address,
                                latitude = lat,
                                longitude = lon,
                            ),
                        )
                        focusMapOn(lat, lon, zoom = 15.6)
                        showAddFavSheet = false
                    },
                    shape = CircleShape,
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                ) {
                    Text("保存常用地点")
                }
                Spacer(Modifier.height(8.dp))
            }
        }
    }
}

@Composable
private fun MapModePill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = if (selected) MaterialTheme.colorScheme.primary else Color.Transparent,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
        )
    }
}

private fun createCirclePinDrawable(
    resources: android.content.res.Resources,
    fillColor: Int,
    ringColor: Int,
    radiusPx: Int,
): BitmapDrawable {
    val size = radiusPx * 2 + 12
    val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bmp)
    val center = size / 2f

    val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.argb(55, 0, 0, 0)
    }
    canvas.drawCircle(center, center + 2f, radiusPx + 3f, shadowPaint)

    val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ringColor
    }
    canvas.drawCircle(center, center, radiusPx + 3f, ringPaint)

    val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = fillColor
    }
    canvas.drawCircle(center, center, radiusPx.toFloat(), fillPaint)

    return BitmapDrawable(resources, bmp)
}
