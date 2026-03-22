package com.acfleming.autotexter.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import org.json.JSONObject

@Entity(tableName = "contacts")
@TypeConverters(ColumnMapConverter::class)
data class Contact(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val phone: String,
    val columns: Map<String, String> = emptyMap()
)

class ColumnMapConverter {
    @TypeConverter
    fun fromMap(map: Map<String, String>): String {
        val json = JSONObject()
        map.forEach { (k, v) -> json.put(k, v) }
        return json.toString()
    }

    @TypeConverter
    fun toMap(json: String): Map<String, String> {
        val obj = JSONObject(json)
        val map = mutableMapOf<String, String>()
        obj.keys().forEach { key -> map[key] = obj.getString(key) }
        return map
    }
}
