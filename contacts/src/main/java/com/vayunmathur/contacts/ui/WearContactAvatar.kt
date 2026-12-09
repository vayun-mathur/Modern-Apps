package com.vayunmathur.contacts.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import com.vayunmathur.library.wearlink.contacts.WearContact
import kotlin.io.encoding.Base64

/**
 * Watch avatar: the snapshot photo when present and decodable, else the
 * letter avatar — same fallback rule as the phone (first letter of the
 * name, uppercased, on the contact's colour).
 */
@Composable
fun WearContactAvatar(contact: WearContact, modifier: Modifier = Modifier) {
    val bitmap = remember(contact.photoBase64) {
        contact.photoBase64?.let { encoded ->
            runCatching {
                val bytes = Base64.decode(encoded)
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
            }.getOrNull()
        }
    }
    Box(modifier.clip(CircleShape), contentAlignment = Alignment.Center) {
        if (bitmap != null) {
            Image(
                bitmap = bitmap,
                contentDescription = contact.name,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().clip(CircleShape),
            )
        } else {
            Box(
                Modifier.fillMaxSize().background(getAvatarColor(contact.id), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = contact.name.firstOrNull()?.uppercase() ?: "",
                    color = Color.White,
                    style = MaterialTheme.typography.body2,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
    }
}
