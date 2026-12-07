package com.nilu.billpad

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Locale
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

data class BillItem(
    var description: String = "",
    var brandOrigin: String = "",
    var quantity: Double = 0.0,
    var unit: String = "Pcs",
    var unitPrice: Double = 0.0
) {
    val total: Double get() = kotlin.math.floor(quantity * unitPrice * 100.0 + 0.5) / 100.0
}

data class BillDocument(
    var id: Long = 0,
    var documentType: String = "bill",
    var billNumber: String = "",
    var date: String = "",
    var customerName: String = "",
    var customerAddress: String = "",
    var indentNo: String = "",
    var poNo: String = "",
    var discount: Double = 0.0,
    var total: Double = 0.0,
    var items: MutableList<BillItem> = mutableListOf()
)

class DocumentStore(context: Context) : SQLiteOpenHelper(context, "nilu_native.sqlite", null, 1) {
    override fun onConfigure(db: SQLiteDatabase) {
        db.setForeignKeyConstraintsEnabled(true)
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE app_user (
                id INTEGER PRIMARY KEY,
                username TEXT NOT NULL,
                password_hash TEXT NOT NULL,
                failed_attempts INTEGER NOT NULL DEFAULT 0,
                locked_until INTEGER NOT NULL DEFAULT 0
            )"""
        )
        db.execSQL(
            """CREATE TABLE documents (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                document_type TEXT NOT NULL,
                bill_number TEXT NOT NULL,
                invoice_date TEXT NOT NULL,
                customer_name TEXT NOT NULL,
                customer_address TEXT NOT NULL DEFAULT '',
                indent_no TEXT NOT NULL DEFAULT '',
                po_no TEXT NOT NULL DEFAULT '',
                discount_amount REAL NOT NULL DEFAULT 0,
                total_amount REAL NOT NULL DEFAULT 0
            )"""
        )
        db.execSQL(
            """CREATE TABLE invoice_items (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                invoice_id INTEGER NOT NULL,
                line_no INTEGER NOT NULL,
                description TEXT NOT NULL,
                brand_origin TEXT NOT NULL DEFAULT '',
                quantity REAL NOT NULL,
                unit TEXT NOT NULL,
                unit_price REAL NOT NULL,
                line_total REAL NOT NULL,
                FOREIGN KEY(invoice_id) REFERENCES documents(id) ON DELETE CASCADE
            )"""
        )
        db.execSQL("CREATE INDEX idx_documents_customer ON documents(customer_name)")
        db.execSQL(
            """CREATE TABLE number_sequences (
                document_type TEXT PRIMARY KEY,
                current_number INTEGER NOT NULL
            )"""
        )
        db.execSQL("INSERT INTO number_sequences(document_type, current_number) VALUES ('bill', 0)")
        db.execSQL("INSERT INTO number_sequences(document_type, current_number) VALUES ('quotation', 0)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {}

    fun accountExists(): Boolean = readableDatabase.rawQuery(
        "SELECT 1 FROM app_user LIMIT 1", null
    ).use { it.moveToFirst() }

    fun createAccount(username: String, password: String): Boolean {
        if (accountExists()) return false
        val values = ContentValues().apply {
            put("username", username.trim())
            put("password_hash", hashPassword(password))
        }
        return writableDatabase.insert("app_user", null, values) > 0
    }

    fun authenticate(username: String, password: String): String {
        val cursor = readableDatabase.rawQuery(
            "SELECT id, username, password_hash, failed_attempts, locked_until FROM app_user WHERE id=1",
            null
        )
        if (!cursor.moveToFirst()) {
            cursor.close()
            return "invalid"
        }
        val id = cursor.getLong(0)
        val expectedUsername = cursor.getString(1)
        val expectedPassword = cursor.getString(2)
        val failed = cursor.getInt(3)
        val lockedUntil = cursor.getLong(4)
        cursor.close()
        if (lockedUntil > System.currentTimeMillis()) return "locked"
        val usernameMatches = MessageDigest.isEqual(
            username.trim().toByteArray(Charsets.UTF_8),
            expectedUsername.toByteArray(Charsets.UTF_8)
        )
        val passwordMatches = verifyPassword(password, expectedPassword)
        return if (usernameMatches && passwordMatches) {
            val values = ContentValues().apply {
                put("failed_attempts", 0)
                put("locked_until", 0)
                if (!expectedPassword.startsWith("pbkdf2-sha1:")) put("password_hash", hashPassword(password))
            }
            writableDatabase.update("app_user", values, "id=?", arrayOf(id.toString()))
            "success"
        } else {
            val nextFailed = (if (lockedUntil > 0) 0 else failed) + 1
            val values = ContentValues().apply {
                put("failed_attempts", nextFailed)
                if (nextFailed >= 5) put("locked_until", System.currentTimeMillis() + 5 * 60 * 1000)
            }
            writableDatabase.update("app_user", values, "id=?", arrayOf(id.toString()))
            if (nextFailed >= 5) "locked" else "invalid"
        }
    }

    private fun hashPassword(password: String): String {
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val spec = PBEKeySpec(password.toCharArray(), salt, 210_000, 256)
        val key = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA1").generateSecret(spec).encoded
        spec.clearPassword()
        return "pbkdf2-sha1:210000:${salt.toHex()}:${key.toHex()}"
    }

    private fun verifyPassword(password: String, encoded: String): Boolean {
        if (!encoded.startsWith("pbkdf2-sha1:")) {
            val legacy = MessageDigest.getInstance("SHA-256").digest(password.toByteArray(Charsets.UTF_8))
            return MessageDigest.isEqual(legacy, encoded.hexToBytes())
        }
        val parts = encoded.split(':')
        if (parts.size != 4) return false
        val iterations = parts[1].toIntOrNull() ?: return false
        if (iterations !in 10_000..1_000_000 || parts[0] != "pbkdf2-sha1") return false
        val salt = parts[2].hexToBytes()
        val expected = parts[3].hexToBytes()
        if (salt.size != 16 || expected.size != 32) return false
        val spec = PBEKeySpec(password.toCharArray(), salt, iterations, expected.size * 8)
        val actual = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA1").generateSecret(spec).encoded
        spec.clearPassword()
        return MessageDigest.isEqual(actual, expected)
    }

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

    private fun String.hexToBytes(): ByteArray {
        if (length % 2 != 0 || !matches(Regex("[0-9a-fA-F]*"))) return byteArrayOf()
        return chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    }

    fun nextDocumentNumber(documentType: String): String {
        val sequenceType = if (documentType == "quotation") "quotation" else "bill"
        val cursor = readableDatabase.rawQuery(
            "SELECT current_number FROM number_sequences WHERE document_type=?",
            arrayOf(sequenceType)
        )
        val number = cursor.use { if (it.moveToFirst()) it.getInt(0) + 1 else 1 }
        return number.toString().padStart(2, '0')
    }

    fun createDocument(document: BillDocument): Long {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val sequenceType = if (document.documentType == "quotation") "quotation" else "bill"
            db.execSQL(
                "UPDATE number_sequences SET current_number=current_number+1 WHERE document_type=?",
                arrayOf(sequenceType)
            )
            val numberCursor = db.rawQuery(
                "SELECT current_number FROM number_sequences WHERE document_type=?",
                arrayOf(sequenceType)
            )
            val number = if (numberCursor.moveToFirst()) numberCursor.getInt(0).toString().padStart(2, '0') else "01"
            numberCursor.close()
            val subtotal = document.items.sumOf { it.total }
            val discount = if (document.documentType == "quotation") 0.0 else document.discount.coerceIn(0.0, subtotal)
            val total = (subtotal - discount).coerceAtLeast(0.0)
            val values = ContentValues().apply {
                put("document_type", document.documentType)
                put("bill_number", number)
                put("invoice_date", document.date)
                put("customer_name", document.customerName.trim())
                put("customer_address", document.customerAddress.trim())
                put("indent_no", document.indentNo.trim())
                put("po_no", document.poNo.trim())
                put("discount_amount", discount)
                put("total_amount", total)
            }
            val id = db.insertOrThrow("documents", null, values)
            insertItems(db, id, document.items)
            db.setTransactionSuccessful()
            return id
        } finally {
            db.endTransaction()
        }
    }

    fun updateDocument(document: BillDocument) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val subtotal = document.items.sumOf { it.total }
            val discount = if (document.documentType == "quotation") 0.0 else document.discount.coerceIn(0.0, subtotal)
            val values = ContentValues().apply {
                put("invoice_date", document.date)
                put("customer_name", document.customerName.trim())
                put("customer_address", document.customerAddress.trim())
                put("indent_no", document.indentNo.trim())
                put("po_no", document.poNo.trim())
                put("discount_amount", discount)
                put("total_amount", (subtotal - discount).coerceAtLeast(0.0))
            }
            db.update("documents", values, "id=?", arrayOf(document.id.toString()))
            db.delete("invoice_items", "invoice_id=?", arrayOf(document.id.toString()))
            insertItems(db, document.id, document.items)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    private fun insertItems(db: SQLiteDatabase, documentId: Long, items: List<BillItem>) {
        items.forEachIndexed { index, item ->
            val values = ContentValues().apply {
                put("invoice_id", documentId)
                put("line_no", index + 1)
                put("description", item.description.trim())
                put("brand_origin", item.brandOrigin.trim())
                put("quantity", item.quantity)
                put("unit", item.unit)
                put("unit_price", item.unitPrice)
                put("line_total", item.total)
            }
            db.insertOrThrow("invoice_items", null, values)
        }
    }

    fun deleteDocument(id: Long) {
        writableDatabase.delete("documents", "id=?", arrayOf(id.toString()))
    }

    fun listDocuments(
        documentType: String,
        search: String = "",
        fromDate: String = "",
        toDate: String = ""
    ): List<BillDocument> {
        val result = mutableListOf<BillDocument>()
        val conditions = mutableListOf("document_type=?")
        val arguments = mutableListOf(documentType)
        if (search.isNotBlank()) {
            conditions += "(bill_number LIKE ? OR customer_name LIKE ?)"
            arguments += "%$search%"
            arguments += "%$search%"
        }
        if (fromDate.isNotBlank()) {
            conditions += "invoice_date>=?"
            arguments += fromDate
        }
        if (toDate.isNotBlank()) {
            conditions += "invoice_date<=?"
            arguments += toDate
        }
        readableDatabase.rawQuery(
            "SELECT * FROM documents WHERE ${conditions.joinToString(" AND ")} ORDER BY invoice_date DESC, id DESC",
            arguments.toTypedArray()
        ).use { cursor ->
            val typeIndex = cursor.getColumnIndexOrThrow("document_type")
            val idIndex = cursor.getColumnIndexOrThrow("id")
            val numberIndex = cursor.getColumnIndexOrThrow("bill_number")
            val dateIndex = cursor.getColumnIndexOrThrow("invoice_date")
            val nameIndex = cursor.getColumnIndexOrThrow("customer_name")
            val addressIndex = cursor.getColumnIndexOrThrow("customer_address")
            val indentIndex = cursor.getColumnIndexOrThrow("indent_no")
            val poIndex = cursor.getColumnIndexOrThrow("po_no")
            val discountIndex = cursor.getColumnIndexOrThrow("discount_amount")
            val totalIndex = cursor.getColumnIndexOrThrow("total_amount")
            while (cursor.moveToNext()) {
                result += BillDocument(
                    id = cursor.getLong(idIndex),
                    documentType = cursor.getString(typeIndex),
                    billNumber = cursor.getString(numberIndex),
                    date = cursor.getString(dateIndex),
                    customerName = cursor.getString(nameIndex),
                    customerAddress = cursor.getString(addressIndex),
                    indentNo = cursor.getString(indentIndex),
                    poNo = cursor.getString(poIndex),
                    discount = cursor.getDouble(discountIndex),
                    total = cursor.getDouble(totalIndex)
                )
            }
        }
        return result
    }

    fun summaryByType(documentType: String): Pair<Int, Double> =
        readableDatabase.rawQuery(
            "SELECT COUNT(*), COALESCE(SUM(total_amount), 0) FROM documents WHERE document_type=?",
            arrayOf(documentType)
        ).use { cursor ->
            if (cursor.moveToFirst()) cursor.getInt(0) to cursor.getDouble(1) else 0 to 0.0
        }

    fun getDocument(id: Long): BillDocument? {
        val cursor = readableDatabase.rawQuery("SELECT * FROM documents WHERE id=?", arrayOf(id.toString()))
        if (!cursor.moveToFirst()) {
            cursor.close()
            return null
        }
        val document = BillDocument(
            id = cursor.getLong(cursor.getColumnIndexOrThrow("id")),
            documentType = cursor.getString(cursor.getColumnIndexOrThrow("document_type")),
            billNumber = cursor.getString(cursor.getColumnIndexOrThrow("bill_number")),
            date = cursor.getString(cursor.getColumnIndexOrThrow("invoice_date")),
            customerName = cursor.getString(cursor.getColumnIndexOrThrow("customer_name")),
            customerAddress = cursor.getString(cursor.getColumnIndexOrThrow("customer_address")),
            indentNo = cursor.getString(cursor.getColumnIndexOrThrow("indent_no")),
            poNo = cursor.getString(cursor.getColumnIndexOrThrow("po_no")),
            discount = cursor.getDouble(cursor.getColumnIndexOrThrow("discount_amount")),
            total = cursor.getDouble(cursor.getColumnIndexOrThrow("total_amount"))
        )
        cursor.close()

        readableDatabase.rawQuery(
            "SELECT * FROM invoice_items WHERE invoice_id=? ORDER BY line_no",
            arrayOf(id.toString())
        ).use { itemCursor ->
            while (itemCursor.moveToNext()) {
                document.items += BillItem(
                    description = itemCursor.getString(itemCursor.getColumnIndexOrThrow("description")),
                    brandOrigin = itemCursor.getString(itemCursor.getColumnIndexOrThrow("brand_origin")),
                    quantity = itemCursor.getDouble(itemCursor.getColumnIndexOrThrow("quantity")),
                    unit = itemCursor.getString(itemCursor.getColumnIndexOrThrow("unit")),
                    unitPrice = itemCursor.getDouble(itemCursor.getColumnIndexOrThrow("unit_price"))
                )
            }
        }
        return document
    }

    fun customers(): List<String> {
        val names = linkedMapOf<String, String>()
        readableDatabase.rawQuery(
            "SELECT customer_name FROM documents WHERE TRIM(customer_name)<>'' ORDER BY id DESC LIMIT 500",
            null
        ).use { cursor ->
            val index = cursor.getColumnIndexOrThrow("customer_name")
            while (cursor.moveToNext()) {
                val name = cursor.getString(index).trim()
                val key = name.lowercase(Locale.ROOT)
                if (name.isNotEmpty() && !names.containsKey(key)) names[key] = name
            }
        }
        return names.values.toList()
    }
}
