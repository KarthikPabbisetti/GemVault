package com.example.gemvault.ui.common

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.util.LruCache
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.gemvault.ui.theme.GemVaultTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val MAX_ICON_CACHE_ENTRIES = 96
private const val MAX_ICON_RASTER_PX = 96

private object AppIconCache {
    private val cache = object : LruCache<String, ImageBitmap>(MAX_ICON_CACHE_ENTRIES) {}

    fun getCached(packageName: String): ImageBitmap? = cache.get(packageName)

    suspend fun getOrLoad(context: Context, packageName: String): ImageBitmap? {
        cache.get(packageName)?.let { return it }
        val appContext = context.applicationContext
        return withContext(Dispatchers.IO) {
            cache.get(packageName)?.let { return@withContext it }
            val drawable = runCatching {
                appContext.packageManager.getApplicationIcon(packageName)
            }.getOrNull() ?: return@withContext null
            val bitmap = drawableToBitmap(drawable).asImageBitmap()
            cache.put(packageName, bitmap)
            bitmap
        }
    }

    private fun drawableToBitmap(drawable: Drawable): Bitmap {
        if (drawable is BitmapDrawable && drawable.bitmap != null) {
            val existing = drawable.bitmap
            if (existing.width <= MAX_ICON_RASTER_PX && existing.height <= MAX_ICON_RASTER_PX) {
                return existing
            }
            val scale = minOf(
                MAX_ICON_RASTER_PX.toFloat() / existing.width.coerceAtLeast(1),
                MAX_ICON_RASTER_PX.toFloat() / existing.height.coerceAtLeast(1)
            )
            val targetW = (existing.width * scale).toInt().coerceAtLeast(1)
            val targetH = (existing.height * scale).toInt().coerceAtLeast(1)
            return Bitmap.createScaledBitmap(existing, targetW, targetH, true)
        }
        val mutableDrawable = drawable.mutate()
        val width = (mutableDrawable.intrinsicWidth.takeIf { it > 0 } ?: MAX_ICON_RASTER_PX)
            .coerceAtMost(MAX_ICON_RASTER_PX)
        val height = (mutableDrawable.intrinsicHeight.takeIf { it > 0 } ?: MAX_ICON_RASTER_PX)
            .coerceAtMost(MAX_ICON_RASTER_PX)
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        mutableDrawable.setBounds(0, 0, canvas.width, canvas.height)
        mutableDrawable.draw(canvas)
        return bitmap
    }
}

fun resolveAppDisplayName(context: Context, packageName: String): String {
    val pm = context.packageManager
    val info = runCatching { pm.getApplicationInfo(packageName, 0) }.getOrNull()
    val label = info?.let { pm.getApplicationLabel(it)?.toString() }
    if (!label.isNullOrBlank()) return label
    return packageName.substringAfterLast('.').replaceFirstChar { it.uppercase() }
}

@Composable
fun AppIconBadge(
    packageName: String,
    fallbackLabel: String,
    modifier: Modifier = Modifier,
    size: Dp = 40.dp
) {
    val context = LocalContext.current
    val colors = GemVaultTheme.colors
    val iconBitmap by produceState<ImageBitmap?>(
        initialValue = AppIconCache.getCached(packageName),
        packageName
    ) {
        value = AppIconCache.getCached(packageName)
        if (value == null) {
            value = AppIconCache.getOrLoad(context, packageName)
        }
    }

    Surface(
        modifier = modifier.size(size),
        shape = RoundedCornerShape(12.dp),
        color = colors.elevatedSheet,
        border = BorderStroke(1.dp, colors.cardBorder)
    ) {
        if (iconBitmap != null) {
            Image(
                bitmap = iconBitmap!!,
                contentDescription = fallbackLabel,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            Box(contentAlignment = Alignment.Center) {
                Text(
                    text = fallbackLabel.take(1).uppercase(),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = colors.primaryAccentBright
                )
            }
        }
    }
}
