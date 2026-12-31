package com.matt.kanacards

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.net.Uri
import android.os.ParcelFileDescriptor
import java.io.File
import java.io.FileNotFoundException

/** A card by its place: which deck, which card in it. */
data class CardRef(val deck: Int, val card: Int)

/** The English meaning of a kanji card ("ki, moku: tree" gives "tree"), or empty for kana. */
val Card.meaning: String get() = note.substringAfter(": ", "")

/** Draws the card as a square cover picture, which is the biggest thing Android Auto's player shows. */
object CarArt {
    private const val SIZE = 800

    fun uri(context: Context, ref: CardRef, shown: Boolean): Uri =
        Uri.parse("content://${context.packageName}.art/${ref.deck}/${ref.card}/${if (shown) 1 else 0}")

    /** The question is the character alone. The answer adds the reading, and the meaning for kanji. */
    fun draw(card: Card, shown: Boolean): Bitmap {
        val bmp = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(Color.parseColor("#3B4611"))
        if (!shown) {
            line(canvas, card.front, SIZE / 2f, 560f, "#FFFFFF")
        } else if (card.meaning.isEmpty()) {
            line(canvas, card.front, 300f, 420f, "#FFFFFF")
            line(canvas, card.reading, 635f, 210f, "#E4F2A0")
        } else {
            line(canvas, card.front, 250f, 360f, "#FFFFFF")
            if (card.reading != card.front) line(canvas, card.reading, 520f, 100f, "#CBCFBB")
            line(canvas, card.meaning, 670f, 120f, "#E4F2A0")
        }
        return bmp
    }

    /** One centered line, made smaller when it's too wide. */
    private fun line(canvas: Canvas, text: String, middle: Float, size: Float, color: String) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = Color.parseColor(color); textAlign = Paint.Align.CENTER; typeface = Typeface.DEFAULT_BOLD
            textLocale = java.util.Locale.JAPAN; textSize = size
        }
        val room = SIZE - 80f
        val wide = p.measureText(text)
        if (wide > room) p.textSize = size * room / wide
        canvas.drawText(text, SIZE / 2f, middle - (p.ascent() + p.descent()) / 2, p)
    }
}

/** Hands the pictures to Android Auto, which only takes them as links. It serves card pictures and nothing else. */
class ArtProvider : ContentProvider() {
    override fun onCreate() = true

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val context = context ?: throw FileNotFoundException()
        val n = uri.pathSegments.map { it.toIntOrNull() ?: throw FileNotFoundException() }
        if (mode != "r" || n.size != 3) throw FileNotFoundException()
        val card = CardStore.all(context).getOrNull(n[0])?.cards?.getOrNull(n[1]) ?: throw FileNotFoundException()
        val shown = n[2] == 1
        // Named by what's on the card, so a changed card gets a new picture.
        val dir = File(context.cacheDir, "art").apply { mkdirs() }
        val file = File(dir, "${n[0]}-${n[1]}-${n[2]}-${(card.front + card.reading + card.note).hashCode()}.png")
        if (file.length() == 0L) {
            val tmp = File.createTempFile("art", null, dir)
            tmp.outputStream().use { CarArt.draw(card, shown).compress(Bitmap.CompressFormat.PNG, 100, it) }
            tmp.renameTo(file)
        }
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun getType(uri: Uri) = "image/png"
    override fun query(u: Uri, p: Array<String>?, s: String?, a: Array<String>?, o: String?) = null
    override fun insert(uri: Uri, values: ContentValues?) = null
    override fun delete(uri: Uri, s: String?, a: Array<String>?) = 0
    override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<String>?) = 0
}
