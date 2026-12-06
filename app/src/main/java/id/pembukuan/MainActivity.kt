package id.pembukuan

import android.app.Application
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.room.withTransaction
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.TextStyle

val Green = Color(0xFF1B9A4B)
val DarkGreen = Color(0xFF0F7A39)
val Red = Color(0xFFE53935)
val BgGray = Color(0xFFF2F4F3)
val expenseCats = listOf("Listrik", "Sewa", "Gaji", "Transport", "Plastik/Kemasan", "Lainnya")

class VM(app: Application) : AndroidViewModel(app) {
    private val db = AppDb.get(app)
    private val dao = db.dao()
    private val sp = app.getSharedPreferences("toko", 0)

    val products = dao.products().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val trxs = dao.trxs().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val items = dao.items().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    var shop by mutableStateOf(
        Shop(
            name = sp.getString("name", "Toko Kelontong") ?: "Toko Kelontong",
            address = sp.getString("addr", "") ?: "",
            phone = sp.getString("phone", "") ?: "",
            footer = sp.getString("footer", "Terima kasih sudah berbelanja") ?: "",
            prefix = sp.getString("prefix", "INV-") ?: "INV-"
        )
    )
    val storeName: String get() = shop.name

    fun saveShop(s: Shop) {
        shop = s
        sp.edit().putString("name", s.name).putString("addr", s.address)
            .putString("phone", s.phone).putString("footer", s.footer)
            .putString("prefix", s.prefix).apply()
    }

    fun saveProduct(p: Product) = viewModelScope.launch {
        if (p.id == 0L) dao.addProduct(p) else dao.updateProduct(p)
    }

    fun removeProduct(p: Product) = viewModelScope.launch { dao.deleteProduct(p) }

    fun sell(lines: List<Item>) = viewModelScope.launch {
        val total = lines.sumOf { it.price * it.qty }
        val cost = lines.sumOf { it.cost * it.qty }
        val title = lines.joinToString(", ") { it.name + " x" + it.qty }
        db.withTransaction {
            val id = dao.addTrx(Trx(ts = System.currentTimeMillis(), isSale = true, total = total, cost = cost, title = title, note = ""))
            dao.addItems(lines.map { it.copy(trxId = id) })
            lines.forEach { if (it.productId > 0) dao.changeStock(it.productId, -it.qty) }
        }
    }

    fun expense(title: String, amount: Long, note: String) = viewModelScope.launch {
        dao.addTrx(Trx(ts = System.currentTimeMillis(), isSale = false, total = amount, cost = 0, title = title, note = note))
    }

    fun remove(t: Trx, its: List<Item>) = viewModelScope.launch {
        db.withTransaction {
            its.forEach { if (it.productId > 0) dao.changeStock(it.productId, it.qty) }
            dao.deleteItems(t.id)
            dao.deleteTrx(t)
        }
    }
}

enum class Scr { HOME, SALE, PRODUCTS, REPORT, SETTINGS }

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        @Suppress("DEPRECATION")
        window.statusBarColor = DarkGreen.toArgb()
        setContent {
            MaterialTheme(colorScheme = lightColorScheme(primary = Green)) { Root() }
        }
    }
}

@Composable
fun Root(vm: VM = viewModel()) {
    var scr by remember { mutableStateOf(Scr.HOME) }
    var showExpense by remember { mutableStateOf(false) }
    var detail by remember { mutableStateOf<Trx?>(null) }
    BackHandler(enabled = scr != Scr.HOME) { scr = Scr.HOME }

    when (scr) {
        Scr.HOME -> Home(vm, { scr = Scr.SALE }, { showExpense = true }, { scr = Scr.PRODUCTS }, { scr = Scr.REPORT }, { detail = it }, { scr = Scr.SETTINGS })
        Scr.SALE -> SaleScreen(vm) { scr = Scr.HOME }
        Scr.PRODUCTS -> ProductScreen(vm) { scr = Scr.HOME }
        Scr.REPORT -> ReportScreen(vm) { scr = Scr.HOME }
        Scr.SETTINGS -> SettingsScreen(vm) { scr = Scr.HOME }
    }
    if (showExpense) ExpenseDialog({ showExpense = false }) { title, amt, note ->
        vm.expense(title, amt, note); showExpense = false
    }
    detail?.let { DetailDialog(vm, it) { detail = null } }
}

fun inPeriod(ts: Long, p: Int): Boolean {
    if (p == 2) return true
    val d = dateOf(ts)
    val now = LocalDate.now()
    return if (p == 0) d == now else YearMonth.from(d) == YearMonth.from(now)
}

@Composable
fun GreenBar(title: String, onBack: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().background(Green).padding(horizontal = 4.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        TextButton(onClick = onBack) { Text("←", color = Color.White, fontSize = 22.sp) }
        Text(title, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 18.sp)
    }
}

// ---------------------------------------------------------------- BERANDA

@Composable
fun Home(
    vm: VM, onSale: () -> Unit, onExpense: () -> Unit,
    onProducts: () -> Unit, onReport: () -> Unit, onOpen: (Trx) -> Unit,
    onSettings: () -> Unit
) {
    val trxs by vm.trxs.collectAsState()
    var period by remember { mutableIntStateOf(0) }
    var menu by remember { mutableStateOf(false) }
    val periodNames = listOf("HARI INI", "BULAN INI", "SEMUA")

    val list = trxs.filter { inPeriod(it.ts, period) }
    val sales = list.filter { it.isSale }.sumOf { it.total }
    val modal = list.filter { it.isSale }.sumOf { it.cost }
    val biaya = list.filter { !it.isSale }.sumOf { it.total }
    val keluar = modal + biaya
    val untung = sales - keluar

    Box(Modifier.fillMaxSize().background(BgGray)) {
        Box(Modifier.fillMaxWidth().height(170.dp).background(Green))
        Column(Modifier.fillMaxSize()) {
            Row(
                Modifier.fillMaxWidth().padding(16.dp, 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    vm.storeName + " ▾", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 18.sp,
                    modifier = Modifier.weight(1f).clickable { onSettings() }
                )
                Box {
                    Surface(
                        shape = MaterialTheme.shapes.small, color = Color.White.copy(alpha = 0.2f),
                        modifier = Modifier.clickable { menu = true }
                    ) {
                        Text(
                            periodNames[period] + " ▾", color = Color.White, fontSize = 12.sp,
                            fontWeight = FontWeight.Bold, modifier = Modifier.padding(10.dp, 6.dp)
                        )
                    }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        periodNames.forEachIndexed { i, n ->
                            DropdownMenuItem(text = { Text(n) }, onClick = { period = i; menu = false })
                        }
                    }
                }
                TextButton(onClick = onSettings, contentPadding = PaddingValues(8.dp, 0.dp)) {
                    Text("⚙", color = Color.White, fontSize = 20.sp)
                }
            }
            Card(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                colors = CardDefaults.cardColors(containerColor = Color.White),
                elevation = CardDefaults.cardElevation(4.dp)
            ) {
                Column(Modifier.padding(16.dp)) {
                    Text("Keuntungan", color = Color.Gray, fontSize = 13.sp)
                    Text(
                        rp(untung), fontSize = 28.sp, fontWeight = FontWeight.Bold,
                        color = if (untung < 0) Red else Color.Black
                    )
                    HorizontalDivider(Modifier.padding(vertical = 10.dp))
                    Row {
                        Column(Modifier.weight(1f)) {
                            Text("Penjualan", color = Color.Gray, fontSize = 12.sp)
                            Text(rp(sales), color = Green, fontWeight = FontWeight.Bold)
                        }
                        Column(Modifier.weight(1f)) {
                            Text("Pengeluaran", color = Color.Gray, fontSize = 12.sp)
                            Text(rp(keluar), color = Red, fontWeight = FontWeight.Bold)
                        }
                    }
                    Text(
                        "Modal barang " + rp(modal) + " · Biaya lain " + rp(biaya),
                        color = Color.Gray, fontSize = 11.sp, modifier = Modifier.padding(top = 8.dp)
                    )
                }
            }
            Row(
                Modifier.fillMaxWidth().padding(16.dp, 12.dp, 16.dp, 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Transaksi", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                OutlinedButton(onClick = onProducts, contentPadding = PaddingValues(12.dp, 0.dp)) { Text("Produk", fontSize = 12.sp) }
                Spacer(Modifier.width(8.dp))
                OutlinedButton(onClick = onReport, contentPadding = PaddingValues(12.dp, 0.dp)) { Text("Laporan", fontSize = 12.sp) }
            }
            if (list.isEmpty()) {
                Box(Modifier.weight(1f).fillMaxWidth(), Alignment.Center) {
                    Text("Belum ada transaksi.\nKetuk PENJUALAN untuk mulai.", color = Color.Gray)
                }
            } else {
                LazyColumn(Modifier.weight(1f).background(Color.White)) {
                    items(list, key = { it.id }) { t ->
                        Row(
                            Modifier.fillMaxWidth().clickable { onOpen(t) }.padding(14.dp, 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(t.title, maxLines = 2, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
                                Text(timeStr(t.ts), color = Color.Gray, fontSize = 11.sp)
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                Text(
                                    (if (t.isSale) "+" else "-") + rp(t.total),
                                    color = if (t.isSale) Green else Red, fontWeight = FontWeight.Bold
                                )
                                if (t.isSale) Text("Modal: " + rp(t.cost), color = Red, fontSize = 10.sp)
                            }
                        }
                        HorizontalDivider()
                    }
                }
            }
            Row(Modifier.fillMaxWidth().background(Color.White).padding(12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    onClick = onSale, modifier = Modifier.weight(1f).height(48.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Green)
                ) { Text("＋ PENJUALAN", fontWeight = FontWeight.Bold) }
                Button(
                    onClick = onExpense, modifier = Modifier.weight(1f).height(48.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Red)
                ) { Text("PENGELUARAN", fontWeight = FontWeight.Bold) }
            }
        }
    }

}

// ---------------------------------------------------------------- PENJUALAN

@Composable
fun SaleScreen(vm: VM, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val products by vm.products.collectAsState()
    var q by remember { mutableStateOf("") }
    val cart = remember { mutableStateMapOf<Long, Int>() }
    val manual = remember { mutableStateListOf<Item>() }
    var showManual by remember { mutableStateOf(false) }

    val shown = products.filter { it.name.contains(q, ignoreCase = true) }
    val lines = products.filter { (cart[it.id] ?: 0) > 0 }
        .map { Item(trxId = 0, productId = it.id, name = it.name, qty = cart[it.id] ?: 1, price = it.price, cost = it.cost) } + manual
    val total = lines.sumOf { it.price * it.qty }

    Column(Modifier.fillMaxSize().background(Color.White)) {
        GreenBar("Penjualan", onClose)
        OutlinedTextField(
            value = q, onValueChange = { q = it }, singleLine = true,
            placeholder = { Text("Cari produk") },
            modifier = Modifier.fillMaxWidth().padding(12.dp, 8.dp)
        )
        LazyColumn(Modifier.weight(1f)) {
            if (products.isEmpty()) item {
                Text(
                    "Belum ada produk. Tambahkan lewat tombol Produk di beranda, atau pakai \"Item lain\" di bawah.",
                    color = Color.Gray, modifier = Modifier.padding(16.dp)
                )
            }
            items(shown, key = { it.id }) { p ->
                val n = cart[p.id] ?: 0
                Row(Modifier.fillMaxWidth().padding(14.dp, 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(p.name, fontWeight = FontWeight.Medium)
                        Text(rp(p.price) + " · stok " + p.stock, color = Color.Gray, fontSize = 12.sp)
                    }
                    if (n > 0) {
                        OutlinedButton(
                            onClick = { if (n <= 1) cart.remove(p.id) else cart[p.id] = n - 1 },
                            contentPadding = PaddingValues(0.dp), modifier = Modifier.size(36.dp)
                        ) { Text("−") }
                        Text(n.toString(), fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 10.dp))
                    }
                    Button(
                        onClick = { cart[p.id] = n + 1 },
                        contentPadding = PaddingValues(0.dp), modifier = Modifier.size(36.dp)
                    ) { Text("+") }
                }
                HorizontalDivider()
            }
            items(manual.toList()) { m ->
                Row(Modifier.fillMaxWidth().padding(14.dp, 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(m.name + " (manual)", fontWeight = FontWeight.Medium)
                        Text(m.qty.toString() + " x " + rp(m.price), color = Color.Gray, fontSize = 12.sp)
                    }
                    TextButton(onClick = { manual.remove(m) }) { Text("Hapus", color = Red) }
                }
                HorizontalDivider()
            }
            item { TextButton(onClick = { showManual = true }, modifier = Modifier.padding(8.dp)) { Text("＋ Item lain (tanpa produk)") } }
        }
        Column(Modifier.fillMaxWidth().background(BgGray).padding(12.dp)) {
            Row(Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
                Text("Total (" + lines.sumOf { it.qty } + " barang)", modifier = Modifier.weight(1f))
                Text(rp(total), fontWeight = FontWeight.Bold, fontSize = 18.sp)
            }
            Button(
                enabled = lines.isNotEmpty(),
                onClick = {
                    vm.sell(lines)
                    Toast.makeText(ctx, "Penjualan tersimpan", Toast.LENGTH_SHORT).show()
                    onClose()
                },
                modifier = Modifier.fillMaxWidth().height(48.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Green)
            ) { Text("SIMPAN PENJUALAN", fontWeight = FontWeight.Bold) }
        }
    }

    if (showManual) {
        var name by remember { mutableStateOf("") }
        var price by remember { mutableStateOf("") }
        var cost by remember { mutableStateOf("") }
        var qty by remember { mutableStateOf("1") }
        val ok = name.isNotBlank() && (price.toLongOrNull() ?: 0L) > 0L && (qty.toIntOrNull() ?: 0) > 0
        AlertDialog(
            onDismissRequest = { showManual = false },
            title = { Text("Item lain") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Nama barang") }, singleLine = true)
                    OutlinedTextField(
                        value = price, onValueChange = { price = it.filter(Char::isDigit).take(10) },
                        label = { Text("Harga jual") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                    )
                    OutlinedTextField(
                        value = cost, onValueChange = { cost = it.filter(Char::isDigit).take(10) },
                        label = { Text("Harga modal (opsional)") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                    )
                    OutlinedTextField(
                        value = qty, onValueChange = { qty = it.filter(Char::isDigit).take(4) },
                        label = { Text("Jumlah") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                    )
                }
            },
            confirmButton = {
                TextButton(enabled = ok, onClick = {
                    manual.add(Item(trxId = 0, productId = 0, name = name.trim(), qty = qty.toInt(), price = price.toLong(), cost = cost.toLongOrNull() ?: 0L))
                    showManual = false
                }) { Text("Tambah") }
            },
            dismissButton = { TextButton(onClick = { showManual = false }) { Text("Batal") } }
        )
    }
}

// ---------------------------------------------------------------- PENGELUARAN

@Composable
fun ExpenseDialog(onDismiss: () -> Unit, onSave: (String, Long, String) -> Unit) {
    var cat by remember { mutableStateOf("") }
    var amount by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    val ok = (amount.toLongOrNull() ?: 0L) > 0L
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Pengeluaran baru") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = amount, onValueChange = { amount = it.filter(Char::isDigit).take(12) },
                    label = { Text("Jumlah (Rp)") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                )
                OutlinedTextField(value = cat, onValueChange = { cat = it }, label = { Text("Kategori") }, singleLine = true)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    expenseCats.forEach { s -> AssistChip(onClick = { cat = s }, label = { Text(s) }) }
                }
                OutlinedTextField(value = note, onValueChange = { note = it }, label = { Text("Catatan (opsional)") })
                Text(
                    "Untuk biaya di luar modal barang (listrik, sewa, gaji, dll). Modal barang sudah dihitung otomatis dari penjualan.",
                    color = Color.Gray, fontSize = 11.sp
                )
            }
        },
        confirmButton = {
            TextButton(enabled = ok, onClick = { onSave(cat.trim().ifBlank { "Lainnya" }, amount.toLong(), note.trim()) }) { Text("Simpan") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Batal") } }
    )
}

// ---------------------------------------------------------------- STRUK / DETAIL

@Composable
fun DetailDialog(vm: VM, t: Trx, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val all by vm.items.collectAsState()
    val its = all.filter { it.trxId == t.id }
    var ask by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (t.isSale) "Struk Penjualan" else "Pengeluaran") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(vm.shop.name, fontWeight = FontWeight.Bold)
                if (vm.shop.address.isNotBlank()) Text(vm.shop.address, color = Color.Gray, fontSize = 12.sp)
                if (vm.shop.phone.isNotBlank()) Text("Telp/WA: " + vm.shop.phone, color = Color.Gray, fontSize = 12.sp)
                if (t.isSale) Text("No: " + invoiceNo(vm.shop.prefix, t.id), fontSize = 12.sp)
                Text(timeStr(t.ts), color = Color.Gray, fontSize = 12.sp)
                HorizontalDivider(Modifier.padding(vertical = 6.dp))
                if (t.isSale) {
                    its.forEach { i ->
                        Text(i.name, fontWeight = FontWeight.Medium)
                        Row(Modifier.fillMaxWidth()) {
                            Text(i.qty.toString() + " x " + rp(i.price), color = Color.Gray, modifier = Modifier.weight(1f))
                            Text(rp(i.qty * i.price))
                        }
                    }
                } else {
                    Text(t.title, fontWeight = FontWeight.Medium)
                    if (t.note.isNotBlank()) Text(t.note, color = Color.Gray)
                }
                HorizontalDivider(Modifier.padding(vertical = 6.dp))
                Row(Modifier.fillMaxWidth()) {
                    Text("Total", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    Text(rp(t.total), fontWeight = FontWeight.Bold)
                }
                if (t.isSale) Text("Modal " + rp(t.cost) + " · Untung " + rp(t.total - t.cost), color = Color.Gray, fontSize = 11.sp)
                if (t.isSale && vm.shop.footer.isNotBlank())
                    Text(vm.shop.footer, color = Color.Gray, fontSize = 11.sp, modifier = Modifier.padding(top = 6.dp))
            }
        },
        confirmButton = {
            Row {
                if (t.isSale) TextButton(onClick = {
                    val i = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_TEXT, receiptText(vm.shop, t, its))
                    }
                    ctx.startActivity(Intent.createChooser(i, "Bagikan struk"))
                }) { Text("Bagikan") }
                TextButton(onClick = onDismiss) { Text("Tutup") }
            }
        },
        dismissButton = { TextButton(onClick = { ask = true }) { Text("Hapus", color = Red) } }
    )
    if (ask) AlertDialog(
        onDismissRequest = { ask = false },
        title = { Text("Hapus transaksi?") },
        text = { Text("Stok barang akan dikembalikan.") },
        confirmButton = { TextButton(onClick = { vm.remove(t, its); ask = false; onDismiss() }) { Text("Hapus", color = Red) } },
        dismissButton = { TextButton(onClick = { ask = false }) { Text("Batal") } }
    )
}

// ---------------------------------------------------------------- PRODUK

@Composable
fun ProductScreen(vm: VM, onClose: () -> Unit) {
    val products by vm.products.collectAsState()
    var q by remember { mutableStateOf("") }
    var edit by remember { mutableStateOf<Product?>(null) }
    var isNew by remember { mutableStateOf(false) }
    val shown = products.filter { it.name.contains(q, ignoreCase = true) }

    Column(Modifier.fillMaxSize().background(Color.White)) {
        GreenBar("Atur Produk", onClose)
        OutlinedTextField(
            value = q, onValueChange = { q = it }, singleLine = true,
            placeholder = { Text("Cari produk") },
            modifier = Modifier.fillMaxWidth().padding(12.dp, 8.dp)
        )
        if (products.isEmpty()) {
            Box(Modifier.weight(1f).fillMaxWidth(), Alignment.Center) {
                Text("Belum ada produk.\nKetuk + PRODUK BARU.", color = Color.Gray)
            }
        } else {
            LazyColumn(Modifier.weight(1f)) {
                items(shown, key = { it.id }) { p ->
                    Row(Modifier.fillMaxWidth().clickable { edit = p }.padding(14.dp, 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(p.name, fontWeight = FontWeight.Medium)
                            Text("Stok: " + p.stock, color = if (p.stock <= 0) Red else Color.Gray, fontSize = 12.sp)
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text(rp(p.price), color = Green, fontWeight = FontWeight.Bold)
                            Text("Modal: " + rp(p.cost), color = Color.Gray, fontSize = 11.sp)
                        }
                    }
                    HorizontalDivider()
                }
            }
        }
        Button(
            onClick = { isNew = true },
            modifier = Modifier.fillMaxWidth().padding(12.dp).height(48.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Green)
        ) { Text("＋ PRODUK BARU", fontWeight = FontWeight.Bold) }
    }

    if (isNew || edit != null) {
        val cur = edit
        var name by remember { mutableStateOf(cur?.name ?: "") }
        var price by remember { mutableStateOf(cur?.price?.toString() ?: "") }
        var cost by remember { mutableStateOf(cur?.cost?.toString() ?: "") }
        var stock by remember { mutableStateOf(cur?.stock?.toString() ?: "0") }
        val close = { isNew = false; edit = null }
        AlertDialog(
            onDismissRequest = { close() },
            title = { Text(if (cur == null) "Produk baru" else "Ubah produk") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Nama produk") }, singleLine = true)
                    OutlinedTextField(
                        value = price, onValueChange = { price = it.filter(Char::isDigit).take(10) },
                        label = { Text("Harga jual") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                    )
                    OutlinedTextField(
                        value = cost, onValueChange = { cost = it.filter(Char::isDigit).take(10) },
                        label = { Text("Harga modal") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                    )
                    OutlinedTextField(
                        value = stock, onValueChange = { stock = it.filter(Char::isDigit).take(6) },
                        label = { Text("Stok") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                    )
                }
            },
            confirmButton = {
                TextButton(enabled = name.isNotBlank() && (price.toLongOrNull() ?: 0L) > 0L, onClick = {
                    vm.saveProduct(Product(
                        id = cur?.id ?: 0L, name = name.trim(), price = price.toLong(),
                        cost = cost.toLongOrNull() ?: 0L, stock = stock.toIntOrNull() ?: 0
                    ))
                    close()
                }) { Text("Simpan") }
            },
            dismissButton = {
                Row {
                    if (cur != null) TextButton(onClick = { vm.removeProduct(cur); close() }) { Text("Hapus", color = Red) }
                    TextButton(onClick = { close() }) { Text("Batal") }
                }
            }
        )
    }
}

// ---------------------------------------------------------------- LAPORAN

@Composable
fun ReportScreen(vm: VM, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val trxs by vm.trxs.collectAsState()
    val allItems by vm.items.collectAsState()
    var monthly by remember { mutableStateOf(false) }
    var ref by remember { mutableStateOf(LocalDate.now()) }

    val list = trxs.filter {
        val d = dateOf(it.ts)
        if (monthly) YearMonth.from(d) == YearMonth.from(ref) else d == ref
    }
    val label = if (monthly) ref.month.getDisplayName(TextStyle.FULL, idLocale) + " " + ref.year else ref.toString()
    val sales = list.filter { it.isSale }.sumOf { it.total }
    val modal = list.filter { it.isSale }.sumOf { it.cost }
    val biaya = list.filter { !it.isSale }.sumOf { it.total }
    val untung = sales - modal - biaya

    val saleIds = list.filter { it.isSale }.map { it.id }.toSet()
    val top = allItems.filter { it.trxId in saleIds }
        .groupBy { it.name }
        .mapValues { e -> e.value.sumOf { it.qty } }
        .toList().sortedByDescending { it.second }.take(5)
    val byCat = list.filter { !it.isSale }.groupBy { it.title }
        .mapValues { e -> e.value.sumOf { it.total } }
        .toList().sortedByDescending { it.second }

    val summary = listOf(
        "Penjualan: " + rp(sales), "Modal barang: " + rp(modal),
        "Biaya lain: " + rp(biaya), "Keuntungan: " + rp(untung)
    )
    val csv = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        uri?.let {
            ctx.contentResolver.openOutputStream(it)?.use { o -> o.write(buildCsv(list).toByteArray()) }
            Toast.makeText(ctx, "CSV tersimpan", Toast.LENGTH_SHORT).show()
        }
    }
    val pdf = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        uri?.let {
            ctx.contentResolver.openOutputStream(it)?.use { o -> buildPdf(vm.storeName + " - Laporan " + label, summary, list, o) }
            Toast.makeText(ctx, "PDF tersimpan", Toast.LENGTH_SHORT).show()
        }
    }

    Column(Modifier.fillMaxSize().background(BgGray)) {
        GreenBar("Laporan", onClose)
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = !monthly, onClick = { monthly = false }, label = { Text("Harian") })
                FilterChip(selected = monthly, onClick = { monthly = true }, label = { Text("Bulanan") })
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(onClick = { ref = if (monthly) ref.minusMonths(1) else ref.minusDays(1) }) { Text("◀") }
                Text(label, fontWeight = FontWeight.Bold)
                TextButton(onClick = { ref = if (monthly) ref.plusMonths(1) else ref.plusDays(1) }) { Text("▶") }
            }
            Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color.White)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Penjualan: " + rp(sales), color = Green)
                    Text("Modal barang: " + rp(modal), color = Red)
                    Text("Biaya lain: " + rp(biaya), color = Red)
                    HorizontalDivider(Modifier.padding(vertical = 4.dp))
                    Text("Keuntungan: " + rp(untung), fontWeight = FontWeight.Bold, fontSize = 18.sp, color = if (untung < 0) Red else Color.Black)
                    Text(list.size.toString() + " transaksi", color = Color.Gray, fontSize = 12.sp)
                }
            }
            if (top.isNotEmpty()) {
                Text("Barang terlaris", fontWeight = FontWeight.Bold)
                top.forEach { (n, q) ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(n, modifier = Modifier.weight(1f)); Text(q.toString() + " terjual")
                    }
                }
            }
            if (byCat.isNotEmpty()) {
                Text("Biaya per kategori", fontWeight = FontWeight.Bold)
                byCat.forEach { (n, v) ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(n); Text(rp(v), color = Red)
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(enabled = list.isNotEmpty(), onClick = { csv.launch("laporan-$label.csv") }) { Text("Ekspor CSV") }
                Button(enabled = list.isNotEmpty(), onClick = { pdf.launch("laporan-$label.pdf") }) { Text("Ekspor PDF") }
            }
        }
    }
}

// ---------------------------------------------------------------- PENGATURAN

@Composable
fun SettingsScreen(vm: VM, onClose: () -> Unit) {
    val ctx = LocalContext.current
    var name by remember { mutableStateOf(vm.shop.name) }
    var addr by remember { mutableStateOf(vm.shop.address) }
    var phone by remember { mutableStateOf(vm.shop.phone) }
    var footer by remember { mutableStateOf(vm.shop.footer) }
    var prefix by remember { mutableStateOf(vm.shop.prefix) }

    Column(Modifier.fillMaxSize().background(BgGray)) {
        GreenBar("Pengaturan", onClose)
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text("Identitas toko", fontWeight = FontWeight.Bold)
            OutlinedTextField(
                value = name, onValueChange = { name = it }, label = { Text("Nama toko") },
                singleLine = true, modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = addr, onValueChange = { addr = it }, label = { Text("Alamat") },
                minLines = 2, modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = phone, onValueChange = { phone = it }, label = { Text("No. telepon / WhatsApp") },
                singleLine = true, modifier = Modifier.fillMaxWidth(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone)
            )
            Text("Struk / nota", fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 6.dp))
            OutlinedTextField(
                value = prefix, onValueChange = { prefix = it.take(8) }, label = { Text("Awalan nomor nota") },
                singleLine = true, modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = footer, onValueChange = { footer = it }, label = { Text("Pesan di bawah struk") },
                minLines = 2, modifier = Modifier.fillMaxWidth()
            )
            Text("Pratinjau struk", color = Color.Gray, fontSize = 12.sp)
            Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color.White)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(name.ifBlank { "Nama toko" }, fontWeight = FontWeight.Bold)
                    if (addr.isNotBlank()) Text(addr, color = Color.Gray, fontSize = 12.sp)
                    if (phone.isNotBlank()) Text("Telp/WA: " + phone, color = Color.Gray, fontSize = 12.sp)
                    HorizontalDivider(Modifier.padding(vertical = 6.dp))
                    Text("No: " + invoiceNo(prefix, 12), fontSize = 12.sp)
                    Text("Nota Penjualan", fontSize = 12.sp)
                    Text("Indomie Goreng", fontWeight = FontWeight.Medium)
                    Row(Modifier.fillMaxWidth()) {
                        Text("3 x " + rp(3500), color = Color.Gray, modifier = Modifier.weight(1f))
                        Text(rp(10500))
                    }
                    HorizontalDivider(Modifier.padding(vertical = 6.dp))
                    Row(Modifier.fillMaxWidth()) {
                        Text("Total", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                        Text(rp(10500), fontWeight = FontWeight.Bold)
                    }
                    if (footer.isNotBlank()) Text(footer, color = Color.Gray, fontSize = 11.sp, modifier = Modifier.padding(top = 6.dp))
                }
            }
            Button(
                onClick = {
                    vm.saveShop(
                        Shop(
                            name = name.trim().ifBlank { "Toko Kelontong" },
                            address = addr.trim(), phone = phone.trim(),
                            footer = footer.trim(), prefix = prefix.trim()
                        )
                    )
                    Toast.makeText(ctx, "Pengaturan tersimpan", Toast.LENGTH_SHORT).show()
                    onClose()
                },
                modifier = Modifier.fillMaxWidth().height(48.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Green)
            ) { Text("SIMPAN", fontWeight = FontWeight.Bold) }
        }
    }
}
