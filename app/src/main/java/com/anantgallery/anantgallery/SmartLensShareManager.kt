package com.anantgallery.anantgallery

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

object SmartLensShareManager {

    private const val TAG = "SmartLensShareManager"
    private const val CARD_WIDTH_PX = 1080
    private const val PLAY_STORE_URL = "https://play.google.com/store/apps/details?id=app.vercel.anant_gallery.twa"

    suspend fun generateAndShareCard(
        context: Context,
        extractedText: String,
        lineCount: Int,
        wordCount: Int
    ) = withContext(Dispatchers.IO) {
        try {
            // 1. Auto-clean old cached files in shared_cards directory (> 24 hours)
            val sharedCardsDir = File(context.cacheDir, "shared_cards")
            if (!sharedCardsDir.exists()) {
                sharedCardsDir.mkdirs()
            } else {
                sharedCardsDir.listFiles()?.forEach { file ->
                    try {
                        if (file.lastModified() < System.currentTimeMillis() - 24 * 60 * 60 * 1000L) {
                            file.delete()
                        }
                    } catch (_: Throwable) {}
                }
            }

            // 2. Measure & Calculate Dimensions
            val paddingPx = 60f
            val contentWidthPx = (CARD_WIDTH_PX - (paddingPx * 2)).toInt()

            // Text Paint for Extracted Text Body
            val bodyTextPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#E2E8F0")
                textSize = 34f
                typeface = Typeface.create("sans-serif", Typeface.NORMAL)
            }

            val truncatedText = extractedText.take(1500)
            val textLayout = createStaticLayout(truncatedText, bodyTextPaint, contentWidthPx)
            val textHeightPx = textLayout.height

            val headerHeightPx = 220f
            val textCardPaddingPx = 48f
            val textCardHeaderHeightPx = 80f
            val centerCardHeightPx = textHeightPx + textCardHeaderHeightPx + (textCardPaddingPx * 2)
            val footerHeightPx = 220f
            val calculatedHeightPx = (headerHeightPx + centerCardHeightPx + footerHeightPx + (paddingPx * 2)).toInt()
            val finalHeightPx = calculatedHeightPx.coerceAtLeast(1080)

            // 3. Create High-Resolution Bitmap & Canvas
            val bitmap = Bitmap.createBitmap(CARD_WIDTH_PX, finalHeightPx, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)

            // Background Gradient (#08090F to #161128)
            val bgGradient = LinearGradient(
                0f, 0f, 0f, finalHeightPx.toFloat(),
                Color.parseColor("#08090F"),
                Color.parseColor("#161128"),
                Shader.TileMode.CLAMP
            )
            val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = bgGradient
            }
            canvas.drawRect(0f, 0f, CARD_WIDTH_PX.toFloat(), finalHeightPx.toFloat(), bgPaint)

            // Midnight Purple Glow Effects (#7E57C2)
            val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#7E57C2")
                alpha = 30
            }
            canvas.drawCircle(CARD_WIDTH_PX.toFloat(), 0f, 400f, glowPaint)

            // A) TOP HEADER
            var currentY = paddingPx

            // App Icon
            val appIconDrawable = ContextCompat.getDrawable(context, R.drawable.ic_smart_lens_scan)
            if (appIconDrawable != null) {
                val iconSize = 72
                appIconDrawable.setTint(Color.parseColor("#7E57C2"))
                appIconDrawable.setBounds(
                    paddingPx.toInt(),
                    currentY.toInt(),
                    paddingPx.toInt() + iconSize,
                    currentY.toInt() + iconSize
                )
                appIconDrawable.draw(canvas)
            }

            // Header Title & Subtitle
            val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#F8FAFC")
                textSize = 38f
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            }
            canvas.drawText("Anant Gallery", paddingPx + 90f, currentY + 46f, titlePaint)

            val subtitlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#94A3B8")
                textSize = 24f
                typeface = Typeface.create("sans-serif", Typeface.NORMAL)
            }
            canvas.drawText("Smart Lens Analysis", paddingPx + 90f, currentY + 76f, subtitlePaint)

            // "OCR ENGINE" Badge
            val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#7E57C2")
                style = Paint.Style.FILL
            }
            val badgeRect = RectF(
                CARD_WIDTH_PX - paddingPx - 200f,
                currentY + 16f,
                CARD_WIDTH_PX - paddingPx,
                currentY + 64f
            )
            canvas.drawRoundRect(badgeRect, 24f, 24f, badgePaint)

            val badgeTextPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                textSize = 20f
                typeface = Typeface.create("sans-serif-bold", Typeface.BOLD)
                textAlign = Paint.Align.CENTER
            }
            canvas.drawText("OCR ENGINE", badgeRect.centerX(), badgeRect.centerY() + 7f, badgeTextPaint)

            currentY += 120f

            // B) CENTER CARD CONTAINER (#11131F with #232738 border)
            val cardRect = RectF(
                paddingPx,
                currentY,
                CARD_WIDTH_PX - paddingPx,
                currentY + centerCardHeightPx
            )

            val cardBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#11131F")
                style = Paint.Style.FILL
            }
            canvas.drawRoundRect(cardRect, 32f, 32f, cardBgPaint)

            val cardStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#232738")
                style = Paint.Style.STROKE
                strokeWidth = 3f
            }
            canvas.drawRoundRect(cardRect, 32f, 32f, cardStrokePaint)

            // Extracted Text Title inside Card
            val textTitlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#F8FAFC")
                textSize = 30f
                typeface = Typeface.create("sans-serif-bold", Typeface.BOLD)
            }
            canvas.drawText("Extracted Text", paddingPx + textCardPaddingPx, currentY + 54f, textTitlePaint)

            // Line & Word Stats Badge inside Card
            val statsPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#7E57C2")
                textSize = 24f
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                textAlign = Paint.Align.RIGHT
            }
            val statsText = "$lineCount lines • $wordCount words"
            canvas.drawText(statsText, CARD_WIDTH_PX - paddingPx - textCardPaddingPx, currentY + 54f, statsPaint)

            // Draw StaticLayout Text Body
            canvas.save()
            canvas.translate(paddingPx + textCardPaddingPx, currentY + textCardHeaderHeightPx + textCardPaddingPx - 10f)
            textLayout.draw(canvas)
            canvas.restore()

            currentY += centerCardHeightPx + 40f

            // C) BOTTOM FOOTER (App Download Branding Only, No Website Link)
            val footerPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#F8FAFC")
                textSize = 28f
                typeface = Typeface.create("sans-serif-bold", Typeface.BOLD)
            }
            canvas.drawText("Anant Gallery • Smart Lens OCR", paddingPx, currentY + 30f, footerPaint)

            val footerSubPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#94A3B8")
                textSize = 22f
                typeface = Typeface.create("sans-serif", Typeface.NORMAL)
            }
            canvas.drawText("Download App on Google Play Store", paddingPx, currentY + 62f, footerSubPaint)

            // "Get App" CTA Pill
            val ctaRect = RectF(
                CARD_WIDTH_PX - paddingPx - 160f,
                currentY + 12f,
                CARD_WIDTH_PX - paddingPx,
                currentY + 62f
            )
            val ctaBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#7E57C2")
                style = Paint.Style.FILL
            }
            canvas.drawRoundRect(ctaRect, 25f, 25f, ctaBgPaint)

            val ctaTextPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                textSize = 22f
                typeface = Typeface.create("sans-serif-bold", Typeface.BOLD)
                textAlign = Paint.Align.CENTER
            }
            canvas.drawText("Get App", ctaRect.centerX(), ctaRect.centerY() + 7f, ctaTextPaint)

            // 4. Save PNG Image File to cacheDir/shared_cards/
            val outputFile = File(sharedCardsDir, "smart_lens_card_${System.currentTimeMillis()}.png")
            FileOutputStream(outputFile).use { out ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
            bitmap.recycle()

            // 5. Generate FileProvider Content URI
            val contentUri: Uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                outputFile
            )

            // 6. Launch Intent.ACTION_SEND with Play Store Link ONLY
            val shareText = """
                📄 Extracted Text via Anant Gallery Smart Lens:

                "$extractedText"

                ----------------------------------------
                ⚡ Scanned with Anant Gallery - Smart Lens OCR
                📱 Download App on Google Play Store: $PLAY_STORE_URL
            """.trimIndent()

            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = "image/png"
                putExtra(Intent.EXTRA_STREAM, contentUri)
                putExtra(Intent.EXTRA_TEXT, shareText)
                clipData = ClipData.newRawUri("Smart Lens Analysis", contentUri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }

            withContext(Dispatchers.Main) {
                val chooser = Intent.createChooser(shareIntent, "Share Smart Lens Card")
                context.startActivity(chooser)
            }

        } catch (e: Throwable) {
            Log.e(TAG, "Failed to generate or share card: ${e.message}", e)
        }
    }

    @Suppress("DEPRECATION")
    private fun createStaticLayout(
        text: CharSequence,
        paint: TextPaint,
        width: Int
    ): StaticLayout {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            StaticLayout.Builder.obtain(text, 0, text.length, paint, width)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                .setLineSpacing(12f, 1f)
                .setIncludePad(true)
                .build()
        } else {
            StaticLayout(text, paint, width, Layout.Alignment.ALIGN_NORMAL, 1f, 12f, true)
        }
    }
}
