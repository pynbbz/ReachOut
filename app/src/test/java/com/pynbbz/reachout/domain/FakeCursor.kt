package com.pynbbz.reachout.domain

import android.content.ContentResolver
import android.database.CharArrayBuffer
import android.database.ContentObserver
import android.database.Cursor
import android.database.DataSetObserver
import android.net.Uri
import android.os.Bundle

/**
 * Lightweight in-memory [Cursor] implementation for pure JVM unit tests.
 */
class FakeCursor(
    private val columns: Array<String>,
    private val rows: List<Array<Any?>>
) : Cursor {

    private var pos = -1
    private var closed = false

    override fun getCount(): Int = rows.size
    override fun getPosition(): Int = pos
    override fun move(offset: Int): Boolean = moveToPosition(pos + offset)
    override fun moveToPosition(position: Int): Boolean {
        if (position < -1 || position > rows.size) return false
        pos = position
        return pos in rows.indices
    }
    override fun moveToFirst(): Boolean = moveToPosition(0)
    override fun moveToLast(): Boolean = moveToPosition(rows.size - 1)
    override fun moveToNext(): Boolean = moveToPosition(pos + 1)
    override fun moveToPrevious(): Boolean = moveToPosition(pos - 1)
    override fun isFirst(): Boolean = pos == 0 && rows.isNotEmpty()
    override fun isLast(): Boolean = pos == rows.size - 1 && rows.isNotEmpty()
    override fun isBeforeFirst(): Boolean = pos < 0 || rows.isEmpty()
    override fun isAfterLast(): Boolean = pos >= rows.size || rows.isEmpty()

    override fun getColumnIndex(columnName: String?): Int =
        if (columnName == null) -1 else columns.indexOf(columnName)

    override fun getColumnIndexOrThrow(columnName: String?): Int {
        val idx = getColumnIndex(columnName)
        if (idx < 0) throw IllegalArgumentException("Column '$columnName' does not exist")
        return idx
    }

    override fun getColumnName(columnIndex: Int): String = columns[columnIndex]
    override fun getColumnNames(): Array<String> = columns.copyOf()
    override fun getColumnCount(): Int = columns.size

    private fun cell(columnIndex: Int): Any? = rows[pos][columnIndex]

    override fun isNull(columnIndex: Int): Boolean = cell(columnIndex) == null

    override fun getType(columnIndex: Int): Int = when (cell(columnIndex)) {
        null -> Cursor.FIELD_TYPE_NULL
        is Byte, is Short, is Int, is Long -> Cursor.FIELD_TYPE_INTEGER
        is Float, is Double -> Cursor.FIELD_TYPE_FLOAT
        is String -> Cursor.FIELD_TYPE_STRING
        is ByteArray -> Cursor.FIELD_TYPE_BLOB
        else -> Cursor.FIELD_TYPE_STRING
    }

    override fun getString(columnIndex: Int): String? = cell(columnIndex)?.toString()
    override fun getLong(columnIndex: Int): Long = when (val v = cell(columnIndex)) {
        is Number -> v.toLong()
        is String -> v.toLong()
        else -> 0L
    }
    override fun getInt(columnIndex: Int): Int = getLong(columnIndex).toInt()
    override fun getShort(columnIndex: Int): Short = getLong(columnIndex).toShort()
    override fun getDouble(columnIndex: Int): Double = when (val v = cell(columnIndex)) {
        is Number -> v.toDouble()
        is String -> v.toDouble()
        else -> 0.0
    }
    override fun getFloat(columnIndex: Int): Float = getDouble(columnIndex).toFloat()
    override fun getBlob(columnIndex: Int): ByteArray? = cell(columnIndex) as? ByteArray

    override fun copyStringToBuffer(columnIndex: Int, buffer: CharArrayBuffer?) {}
    @Deprecated("Deprecated in Android Cursor")
    override fun deactivate() {}
    @Deprecated("Deprecated in Android Cursor")
    override fun requery(): Boolean = false
    override fun close() { closed = true }
    override fun isClosed(): Boolean = closed
    override fun registerContentObserver(observer: ContentObserver?) {}
    override fun unregisterContentObserver(observer: ContentObserver?) {}
    override fun registerDataSetObserver(observer: DataSetObserver?) {}
    override fun unregisterDataSetObserver(observer: DataSetObserver?) {}
    override fun setNotificationUri(cr: ContentResolver?, uri: Uri?) {}
    override fun getNotificationUri(): Uri? = null
    override fun getWantsAllOnMoveCalls(): Boolean = false
    override fun setExtras(extras: Bundle?) {}
    override fun getExtras(): Bundle = Bundle.EMPTY
    override fun respond(extras: Bundle?): Bundle = Bundle.EMPTY
}
