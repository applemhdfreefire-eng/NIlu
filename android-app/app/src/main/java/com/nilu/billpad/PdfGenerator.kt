package com.nilu.billpad

import android.content.ContentValues
import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.LinearGradient
import android.graphics.Shader
import android.graphics.pdf.PdfDocument
import android.os.Build
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import android.provider.MediaStore
import java.io.File
import java.io.FileOutputStream
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.Locale
import kotlin.math.roundToInt
import kotlin.math.roundToLong

object PdfGenerator {
    private const val PAGE_WIDTH = 595
    private const val PAGE_HEIGHT = 842
    private val amountFormat = DecimalFormat("#,##0.##", DecimalFormatSymbols(Locale("en", "US")))

    fun create(context: Context, document: BillDocument, challan: Boolean = false): File? {
        val pdf = buildDocument(context, document, challan)
        val type = if (document.documentType == "quotation") "quotation" else if (challan) "challan" else "bill"
        val fileName = "nilu-$type-${document.billNumber}.pdf"
        val output = save(context, pdf, fileName)
        pdf.close()
        return output
    }

    class PdfPrintAdapter(
        private val context: Context,
        private val document: BillDocument,
        private val challan: Boolean
    ) : PrintDocumentAdapter() {
        private var pdf: PdfDocument? = null

        override fun onLayout(
            oldAttributes: PrintAttributes?,
            newAttributes: PrintAttributes?,
            cancellationSignal: android.os.CancellationSignal?,
            callback: LayoutResultCallback?,
            extras: android.os.Bundle?
        ) {
            pdf?.close()
            pdf = PdfGenerator.buildDocument(context, document, challan)
            val info = PrintDocumentInfo.Builder("Nilu-${document.billNumber}.pdf")
                .setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT)
                .setPageCount(if (document.items.isEmpty()) 1 else (document.items.size + 19) / 20)
                .build()
            callback?.onLayoutFinished(info, true)
        }

        override fun onWrite(
            pages: Array<out PageRange>?,
            destination: ParcelFileDescriptor?,
            cancellationSignal: android.os.CancellationSignal?,
            callback: WriteResultCallback?
        ) {
            try {
                val fileDescriptor = destination ?: throw IllegalStateException("Print destination is missing.")
                FileOutputStream(fileDescriptor.fileDescriptor).use { output ->
                    pdf?.writeTo(output)
                }
                callback?.onWriteFinished(arrayOf(PageRange(0, (if (document.items.isEmpty()) 1 else (document.items.size + 19) / 20) - 1)))
            } catch (_: Exception) {
                callback?.onWriteFailed("Could not create printable PDF.")
            }
        }

        override fun onFinish() {
            pdf?.close()
            pdf = null
        }
    }

    fun buildDocument(context: Context, document: BillDocument, challan: Boolean = false): PdfDocument {
        val pdf = PdfDocument()
        val pages = if (document.items.isEmpty()) listOf(emptyList()) else document.items.chunked(20)
        pages.forEachIndexed { index, pageItems ->
            val pageInfo = PdfDocument.PageInfo.Builder(PAGE_WIDTH, PAGE_HEIGHT, index + 1).create()
            val page = pdf.startPage(pageInfo)
            drawPage(context, page.canvas, document, pageItems, index, pages.size, challan)
            pdf.finishPage(page)
        }
        return pdf
    }

    fun drawPreview(
        context: Context,
        canvas: Canvas,
        document: BillDocument,
        challan: Boolean,
        width: Float,
        height: Float
    ) {
        val pages = if (document.items.isEmpty()) listOf(emptyList()) else document.items.chunked(20)
        canvas.save()
        canvas.scale(width / PAGE_WIDTH, height / PAGE_HEIGHT)
        drawPage(context, canvas, document, pages.first(), 0, pages.size, challan)
        canvas.restore()
    }

    private fun save(context: Context, pdf: PdfDocument, fileName: String): File? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                put(MediaStore.MediaColumns.MIME_TYPE, "application/pdf")
                put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return null
            return try {
                context.contentResolver.openOutputStream(uri)?.use { pdf.writeTo(it) }
                values.clear()
                values.put(MediaStore.MediaColumns.IS_PENDING, 0)
                context.contentResolver.update(uri, values, null, null)
                File(Environment.DIRECTORY_DOWNLOADS, fileName)
            } catch (error: Exception) {
                null
            }
        }
        val directory = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        if (!directory.exists()) directory.mkdirs()
        val file = File(directory, fileName)
        return try {
            FileOutputStream(file).use { pdf.writeTo(it) }
            file
        } catch (_: Exception) {
            null
        }
    }

    private fun drawPage(
        context: Context,
        canvas: Canvas,
        document: BillDocument,
        items: List<BillItem>,
        pageIndex: Int,
        pageCount: Int,
        challan: Boolean
    ) {
        val scale = PAGE_WIDTH / 816f
        val designHeight = PAGE_HEIGHT / scale
        canvas.save()
        canvas.scale(scale, scale)
        val title = Paint().apply {
            isAntiAlias = true
            color = Color.rgb(53, 43, 135)
            textSize = 39f
            typeface = Typeface.create("serif", Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        val companyName = Paint().apply {
            isAntiAlias = true
            color = Color.rgb(20, 121, 110)
            textSize = 29f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
            letterSpacing = 0.05f
        }
        val tagline = Paint().apply {
            isAntiAlias = true
            color = Color.WHITE
            textSize = 12f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        val text = Paint().apply {
            isAntiAlias = true
            color = Color.rgb(40, 36, 50)
            textSize = 13f
            typeface = Typeface.create("sans-serif", Typeface.NORMAL)
        }
        val small = Paint().apply {
            isAntiAlias = true
            color = Color.rgb(70, 65, 82)
            textSize = 11f
        }
        val bold = Paint().apply {
            isAntiAlias = true
            color = Color.rgb(40, 36, 50)
            textSize = 13f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val border = Paint().apply {
            isAntiAlias = true
            color = Color.rgb(101, 81, 141)
            strokeWidth = 1f
            style = Paint.Style.STROKE
        }
        val purple = Color.rgb(73, 53, 157)
        val teal = Color.rgb(22, 140, 131)
        canvas.drawColor(Color.WHITE)

        BitmapFactory.decodeResource(context.resources, R.drawable.nilu_logo)?.let { logo ->
            val watermarkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { alpha = 22 }
            canvas.drawBitmap(logo, null, RectF(258f, (designHeight - 300f) / 2f, 558f, (designHeight + 300f) / 2f), watermarkPaint)
            logo.recycle()
        }

        val header = RectF(0f, 0f, 816f, 151f)
        val headerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, 816f, 0f,
                intArrayOf(Color.rgb(255, 248, 237), Color.rgb(255, 250, 244), Color.rgb(248, 233, 241)),
                null,
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(header, headerPaint)
        canvas.drawRect(0f, 147f, 816f, 151f, Paint().apply { color = Color.rgb(64, 51, 149) })

        BitmapFactory.decodeResource(context.resources, R.drawable.nilu_logo)?.let { logo ->
            canvas.drawBitmap(logo, null, RectF(20f, 32f, 84f, 96f), Paint(Paint.ANTI_ALIAS_FLAG))
            logo.recycle()
        }
        title.textAlign = Paint.Align.CENTER
        canvas.drawText("মেসার্স নিলু সুইং পার্টস", 408f, 55f, title)
        canvas.drawText("M/S. NILU SEWING PARTS", 408f, 89f, companyName)
        val suffix = Paint(companyName).apply { textSize = 17f; letterSpacing = 0f; color = Color.rgb(53, 48, 68) }
        canvas.drawText("(Sewing Centre)", 408f, 109f, suffix)
        canvas.drawRect(20f, 119f, 796f, 147f, Paint().apply { color = Color.rgb(64, 51, 149) })
        canvas.drawText("All Kinds of Garments Machine Spare Parts, Needles, Accessories, Retailer, Whole Seller & Supplier.", 408f, 138f, tagline)

        val badgeText = if (document.documentType == "quotation") "PRICE QUOTATION" else if (challan) "CHALLAN" else "BILL"
        val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = if (badgeText == "PRICE QUOTATION") 12f else 20f
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create("serif", Typeface.BOLD_ITALIC)
        }
        canvas.drawRoundRect(RectF(655f, 0f, 816f, 40f), 0f, 0f, Paint().apply { color = Color.rgb(182, 45, 131) })
        canvas.drawText(badgeText, 735f, 27f, badgePaint)

        val metaY = 151f
        canvas.drawRect(0f, metaY, 816f, 212f, Paint().apply { color = Color.rgb(231, 242, 239) })
        canvas.drawRect(20f, 168f, 71f, 194f, Paint().apply { color = teal })
        canvas.drawText("No.", 45f, 186f, Paint(badgePaint).apply { textSize = 13f })
        canvas.drawText(document.billNumber, 84f, 188f, Paint(bold).apply { textSize = 16f })
        val documentTitle = if (document.documentType == "quotation") "PRICE QUOTATION" else if (challan) "DELIVERY CHALLAN" else "BILL / MEMO"
        canvas.drawText(
            if (pageIndex > 0) "$documentTitle - CONTINUED" else documentTitle,
            408f, 188f,
            Paint(bold).apply { color = Color.rgb(64, 51, 149); textSize = 20f; textAlign = Paint.Align.CENTER; typeface = Typeface.create("serif", Typeface.BOLD) }
        )
        canvas.drawRect(602f, 168f, 662f, 194f, Paint().apply { color = Color.rgb(182, 45, 131) })
        canvas.drawText("Date", 632f, 186f, Paint(badgePaint).apply { textSize = 13f })
        canvas.drawRect(662f, 168f, 796f, 194f, Paint().apply { color = Color.WHITE; style = Paint.Style.FILL })
        canvas.drawRect(662f, 168f, 796f, 194f, border)
        canvas.drawText(formatDate(document.date), 729f, 186f, Paint(text).apply { textAlign = Paint.Align.CENTER })

        val customerY = 212f
        val customerBottom = customerY + 70f
        canvas.drawRect(20f, customerY, 796f, customerBottom, border)
        listOf("Name" to document.customerName, "Address" to customerAddress(document)).forEachIndexed { index, pair ->
            val y = customerY + index * 35f
            if (index > 0) canvas.drawLine(20f, y, 796f, y, border)
            canvas.drawRect(20f, y, 114f, y + 35f, Paint().apply { color = purple })
            canvas.drawText(pair.first, 31f, y + 22f, Paint(badgePaint).apply { textSize = 14f; textAlign = Paint.Align.LEFT })
            canvas.drawText(truncate(pair.second, 88), 126f, y + 22f, text)
        }

        val tableTop = customerBottom
        val headerHeight = 39f
        val rowHeight = 22f
        val tableBottom = tableTop + headerHeight + rowHeight * 20f
        val columns = floatArrayOf(20f, 75f, 478f, 581f, 684f, 796f)
        canvas.drawRect(20f, tableTop, 796f, tableTop + headerHeight, Paint().apply { color = purple })
        val headerPaintText = Paint(badgePaint).apply { textSize = 13f; textAlign = Paint.Align.CENTER; typeface = Typeface.create("serif", Typeface.BOLD) }
        canvas.drawText("SL.", (columns[0] + columns[1]) / 2f, tableTop + 25f, headerPaintText)
        canvas.drawText("Description", (columns[1] + columns[2]) / 2f, tableTop + 25f, headerPaintText)
        canvas.drawText("Quantity", (columns[2] + columns[3]) / 2f, tableTop + 25f, headerPaintText)
        canvas.drawText("Rate", (columns[3] + columns[4]) / 2f, tableTop + 25f, headerPaintText)
        canvas.drawText("Taka", (columns[4] + columns[5]) / 2f, tableTop + 25f, headerPaintText)

        val serialFill = Paint().apply { color = Color.rgb(240, 238, 249) }
        canvas.drawRect(20f, tableTop + headerHeight, 75f, tableBottom, serialFill)
        for (i in 0..20) {
            val y = tableTop + headerHeight + i * rowHeight
            canvas.drawLine(20f, y, 796f, y, border)
        }
        columns.forEach { x -> canvas.drawLine(x, tableTop, x, tableBottom, border) }

        items.forEachIndexed { rowIndex, item ->
            val y = tableTop + headerHeight + rowIndex * rowHeight
            canvas.drawText((pageIndex * 20 + rowIndex + 1).toString().padStart(2, '0'), 47f, y + 18f, Paint(text).apply { textAlign = Paint.Align.CENTER })
            val description = item.description + if (item.brandOrigin.isNotBlank()) " - ${item.brandOrigin}" else ""
            canvas.drawText(truncate(description, 68), 84f, y + 18f, text)
            canvas.drawText("${formatQuantity(item.quantity)} ${item.unit}", 529f, y + 18f, Paint(text).apply { textAlign = Paint.Align.CENTER })
            if (!challan) {
                canvas.drawText(amountFormat.format(item.unitPrice), 674f, y + 18f, Paint(text).apply { textAlign = Paint.Align.RIGHT })
                canvas.drawText(amountFormat.format(item.total), 787f, y + 18f, Paint(text).apply { textAlign = Paint.Align.RIGHT })
            }
        }

        val isLast = pageIndex == pageCount - 1
        var footerTop = tableBottom
        if (!challan && isLast) {
            val subtotal = document.items.sumOf { it.total }
            if (document.discount > 0.0) {
                drawTotalRow(canvas, footerTop, "Subtotal", amountFormat.format(subtotal), false)
                footerTop += 28f
                drawTotalRow(canvas, footerTop, "Discount", "-${amountFormat.format(document.discount)}", false, true)
                footerTop += 28f
                drawTotalRow(canvas, footerTop, "Grand Total", amountFormat.format(document.total), true)
                footerTop += 42f
            } else {
                drawTotalRow(canvas, footerTop, "Total", amountFormat.format(document.total), true)
                footerTop += 42f
            }
            canvas.drawRect(20f, footerTop, 796f, footerTop + 45f, Paint().apply { color = Color.WHITE })
            canvas.drawRect(20f, footerTop, 796f, footerTop + 45f, border)
            canvas.drawText("In Words:", 31f, footerTop + 27f, Paint(bold).apply { color = Color.rgb(64, 51, 149) })
            canvas.drawText(truncate(numberToWords(document.total), 105), 100f, footerTop + 27f, small)
            footerTop += 45f
            canvas.drawRoundRect(RectF(290f, footerTop + 12f, 526f, footerTop + 39f), 2f, 2f, Paint().apply { color = purple })
            canvas.drawText("Goods once sold can not be returned.", 408f, footerTop + 30f, Paint(badgePaint).apply { textSize = 11f })
        }

        val contactHeight = 54f
        val bottomBorderHeight = 9f
        val contactTop = designHeight - contactHeight - bottomBorderHeight
        if (isLast) {
            val signatureTop = contactTop - 88f
            val signatureY = signatureTop + 67f
            canvas.drawLine(48f, signatureY, 285f, signatureY, Paint().apply { color = Color.rgb(87, 81, 95); strokeWidth = 1f })
            canvas.drawLine(531f, signatureY, 768f, signatureY, Paint().apply { color = Color.rgb(87, 81, 95); strokeWidth = 1f })
            canvas.drawText("Receiver Signature", 166f, signatureTop + 86f, Paint(small).apply { textAlign = Paint.Align.CENTER })
            canvas.drawText("For: M/S. NILU SEWING PARTS", 649f, signatureTop + 86f, Paint(small).apply { textAlign = Paint.Align.CENTER })
            BitmapFactory.decodeResource(context.resources, R.drawable.nilu_signature)?.let { signature ->
                canvas.drawBitmap(signature, null, RectF(629f, signatureTop + 2f, 669f, signatureTop + 46f), Paint(Paint.ANTI_ALIAS_FLAG))
                signature.recycle()
            }
        }
        canvas.drawRect(0f, contactTop, 816f, contactTop + contactHeight, Paint().apply { color = Color.rgb(21, 156, 147) })
        canvas.drawText("154/3, Iqbal Helal Super Market, 129 Goshail Quater, Reazuddin Bazar, Chattogram, Bangladesh", 408f, contactTop + 21f, Paint(tagline).apply { textSize = 12f })
        val contact = Paint(tagline).apply { textSize = 13f }
        canvas.drawText("01829-459115, 01321-860481     E-mail: jonybarua9115@gmail.com", 408f, contactTop + 42f, contact)
        canvas.drawRect(0f, designHeight - bottomBorderHeight, 816f, designHeight, Paint().apply { color = Color.rgb(21, 156, 147) })
        canvas.restore()
    }

    private fun drawTotalRow(canvas: Canvas, top: Float, label: String, amount: String, grand: Boolean, discount: Boolean = false) {
        val height = if (grand) 42f else 28f
        val rowPaint = Paint().apply {
            color = when {
                grand -> Color.rgb(22, 140, 131)
                discount -> Color.rgb(245, 248, 247)
                else -> Color.rgb(245, 248, 247)
            }
        }
        canvas.drawRect(20f, top, 796f, top + height, rowPaint)
        canvas.drawRect(20f, top, 796f, top + height, Paint().apply {
            color = Color.rgb(101, 81, 141)
            style = Paint.Style.STROKE
            strokeWidth = 1f
        })
        val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (grand) Color.WHITE else if (discount) Color.rgb(162, 79, 68) else Color.rgb(82, 103, 123)
            textSize = if (grand) 14f else 12f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.RIGHT
        }
        val amountPaint = Paint(labelPaint).apply { textAlign = Paint.Align.RIGHT }
        canvas.drawText(label, 674f, top + if (grand) 27f else 19f, labelPaint)
        canvas.drawText(amount, 787f, top + if (grand) 27f else 19f, amountPaint)
    }

    private fun customerAddress(document: BillDocument): String {
        val extras = listOfNotNull(
            document.indentNo.takeIf { it.isNotBlank() }?.let { "Indent No: $it" },
            document.poNo.takeIf { it.isNotBlank() }?.let { "PO: $it" }
        )
        return listOf(document.customerAddress.takeIf { it.isNotBlank() }, extras.joinToString(", ").takeIf { it.isNotBlank() })
            .filterNotNull().joinToString(", ")
    }

    private fun truncate(value: String, limit: Int): String =
        if (value.length <= limit) value else value.take(limit - 3) + "..."

    private fun formatDate(value: String): String {
        val parts = value.split("-")
        return if (parts.size == 3) "${parts[2]} / ${parts[1]} / ${parts[0]}" else value
    }

    private fun formatQuantity(value: Double): String =
        if (value == value.roundToInt().toDouble()) value.roundToInt().toString()
        else DecimalFormat("0.##", DecimalFormatSymbols(Locale.US)).format(value)

    fun numberToWords(value: Double): String {
        if (value < 0 || value > 999999999.99) {
            return "${amountFormat.format(value)} Taka Only"
        }
        val paisaTotal = (value * 100).roundToLong()
        val taka = (paisaTotal / 100).toInt()
        val paisa = (paisaTotal % 100).toInt()
        if (taka == 0 && paisa == 0) return "Zero Taka Only"
        val crore = taka / 10000000
        var remainder = taka % 10000000
        val lac = remainder / 100000
        remainder %= 100000
        val thousand = remainder / 1000
        remainder %= 1000
        val hundred = remainder / 100
        remainder %= 100
        val parts = mutableListOf<String>()
        if (crore > 0) parts += "${small(crore)} Crore"
        if (lac > 0) parts += "${small(lac)} Lac"
        if (thousand > 0) parts += "${small(thousand)} Thousand"
        if (hundred > 0) parts += "${small(hundred)} Hundred"
        if (remainder > 0) parts += small(remainder)
        var words = parts.joinToString(" ")
        if (words.isEmpty()) words = "Zero"
        words += " Taka"
        if (paisa > 0) words += " & ${small(paisa)} Paisa"
        return "$words Only"
    }

    private fun small(value: Int): String {
        val ones = arrayOf("Zero","One","Two","Three","Four","Five","Six","Seven","Eight","Nine","Ten","Eleven","Twelve","Thirteen","Fourteen","Fifteen","Sixteen","Seventeen","Eighteen","Nineteen")
        val tens = arrayOf("", "", "Twenty","Thirty","Forty","Fifty","Sixty","Seventy","Eighty","Ninety")
        var n = value
        val result = StringBuilder()
        if (n >= 100) {
            result.append(ones[n / 100]).append(" Hundred")
            n %= 100
            if (n > 0) result.append(" & ")
        }
        if (n >= 20) {
            result.append(tens[n / 10])
            n %= 10
            if (n > 0) result.append(" ").append(ones[n])
        } else if (n > 0) {
            result.append(ones[n])
        }
        return result.toString()
    }
}
