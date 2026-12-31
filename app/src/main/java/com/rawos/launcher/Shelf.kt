package com.rawos.launcher

import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.os.UserHandle
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.nio.ByteBuffer

/**
 * The apps as they were last seen, with their icons ready to be drawn. Making them again takes
 * seconds: too long when Android has shut RawOs down and a finger is already there.
 */
class Shelf(private val c: Context) {
    /** [stamp] changes with each update of the app. */
    class Kept(val app: App, val stamp: String, val icon: Icon)

    private val file get() = File(c.cacheDir, "shelf")

    /** Anything that changes all the icons or the names. */
    private fun mark(size: Int, color: Boolean, dark: Boolean): String {
        val version = runCatching { c.packageManager.getPackageInfo(c.packageName, 0).lastUpdateTime }.getOrDefault(0L)
        return "1 $version ${Build.FINGERPRINT} ${c.resources.configuration.locales.toLanguageTags()} $size $color $dark"
    }

    /** Called with nothing when there is no list for these settings, or when it cannot be read. */
    fun read(size: Int, color: Boolean, dark: Boolean, user: (Long) -> UserHandle?): List<Kept> = runCatching {
        if (!file.exists()) return emptyList()
        DataInputStream(file.inputStream().buffered(1 shl 16)).use { s ->
            if (s.readUTF() != mark(size, color, dark)) return emptyList()
            (0 until s.readInt()).mapNotNull {
                val key = s.readUTF(); val label = s.readUTF(); val name = s.readUTF(); val owner = user(s.readLong())
                val system = s.readBoolean(); val kind = s.readInt(); val stamp = s.readUTF()
                val mask = s.readBoolean(); val edge = s.readInt(); val side = s.readInt()
                val bytes = ByteArray(s.readInt()).also(s::readFully)
                val part = ComponentName.unflattenFromString(name)
                if (owner == null || part == null) return@mapNotNull null
                val picture = if (mask) Bitmap.createBitmap(side, side, Bitmap.Config.ALPHA_8).also { it.copyPixelsFromBuffer(ByteBuffer.wrap(bytes)) }
                else BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inScaled = false }) ?: return emptyList()
                Kept(App(key, label, part, owner, system, kind), stamp, Icon(picture, mask, edge))
            }
        }
    }.getOrDefault(emptyList())

    fun write(all: List<Kept>, size: Int, color: Boolean, dark: Boolean, serial: (UserHandle) -> Long) {
        val next = File(c.cacheDir, "shelf.new")
        runCatching {
            DataOutputStream(next.outputStream().buffered(1 shl 16)).use { s ->
                s.writeUTF(mark(size, color, dark)); s.writeInt(all.size)
                for (k in all) {
                    val a = k.app; val b = k.icon.bitmap
                    val bytes = if (k.icon.mask) ByteArray(b.byteCount).also { b.copyPixelsToBuffer(ByteBuffer.wrap(it)) }
                    else ByteArrayOutputStream(1 shl 15).also { b.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
                    s.writeUTF(a.key); s.writeUTF(a.label); s.writeUTF(a.component.flattenToString()); s.writeLong(serial(a.user))
                    s.writeBoolean(a.system); s.writeInt(a.kind); s.writeUTF(k.stamp)
                    s.writeBoolean(k.icon.mask); s.writeInt(k.icon.edge); s.writeInt(b.width); s.writeInt(bytes.size); s.write(bytes)
                }
            }
            // Never half a list
            next.renameTo(file)
        }.onFailure { next.delete() }
    }
}
