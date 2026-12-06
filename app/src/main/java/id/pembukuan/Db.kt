package id.pembukuan

import android.content.Context
import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "product")
data class Product(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val price: Long,   // harga jual
    val cost: Long,    // harga modal
    val stock: Int
)

@Entity(tableName = "trx")
data class Trx(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val ts: Long,            // waktu (epoch millis)
    val isSale: Boolean,     // true = penjualan, false = pengeluaran
    val total: Long,
    val cost: Long,          // total modal barang (penjualan saja)
    val title: String,
    val note: String
)

@Entity(tableName = "item")
data class Item(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val trxId: Long,
    val productId: Long,     // 0 = item manual
    val name: String,
    val qty: Int,
    val price: Long,
    val cost: Long
)

@Dao
interface TokoDao {
    @Query("SELECT * FROM product ORDER BY name COLLATE NOCASE")
    fun products(): Flow<List<Product>>

    @Insert suspend fun addProduct(p: Product)
    @Update suspend fun updateProduct(p: Product)
    @Delete suspend fun deleteProduct(p: Product)

    @Query("SELECT * FROM trx ORDER BY ts DESC")
    fun trxs(): Flow<List<Trx>>

    @Query("SELECT * FROM item")
    fun items(): Flow<List<Item>>

    @Insert suspend fun addTrx(t: Trx): Long
    @Insert suspend fun addItems(i: List<Item>)
    @Delete suspend fun deleteTrx(t: Trx)

    @Query("DELETE FROM item WHERE trxId = :id")
    suspend fun deleteItems(id: Long)

    @Query("UPDATE product SET stock = stock + :q WHERE id = :id")
    suspend fun changeStock(id: Long, q: Int)
}

@Database(entities = [Product::class, Trx::class, Item::class], version = 1, exportSchema = false)
abstract class AppDb : RoomDatabase() {
    abstract fun dao(): TokoDao

    companion object {
        @Volatile private var inst: AppDb? = null
        fun get(c: Context): AppDb = inst ?: synchronized(this) {
            inst ?: Room.databaseBuilder(c.applicationContext, AppDb::class.java, "toko.db")
                .build().also { inst = it }
        }
    }
}
