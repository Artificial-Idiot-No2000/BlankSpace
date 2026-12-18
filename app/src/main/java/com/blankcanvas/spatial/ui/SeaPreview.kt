package com.blankcanvas.spatial.ui

import androidx.compose.foundation.Image
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.layout.ContentScale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Both windows show the same camera view rendered from the bundled room. */
@Composable
internal fun seaPreview(): ImageBitmap? {
    val context = LocalContext.current
    val view by produceState<ImageBitmap?>(null, context) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                context.assets.open("atelier/portal.png").use {
                    android.graphics.BitmapFactory.decodeStream(it)?.asImageBitmap()
                }
            }.getOrNull()
        }
    }
    return view
}

@Composable
internal fun SeaPortrait(modifier: Modifier) {
    seaPreview()?.let { Image(it, null, modifier, contentScale = ContentScale.Crop) }
}
