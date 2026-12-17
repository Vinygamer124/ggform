package vn.formsmart

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.*
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts.*
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.google.android.gms.auth.api.identity.*
import com.google.android.gms.common.api.Scope
import org.json.*
import kotlin.concurrent.thread

class Card(start: JSONObject) { var json by mutableStateOf(start) 
  fun edit(f: JSONObject.() -> Unit) { json = json.copy().apply(f) } }

class MainActivity : ComponentActivity() {
  var token by mutableStateOf<String?>(null)
  var busy by mutableStateOf(false)
  var message by mutableStateOf<String?>(null)
  var editing by mutableStateOf(false)
  var forms by mutableStateOf(listOf<JSONObject>())
  var formId by mutableStateOf<String?>(null)
  var formTitle by mutableStateOf(""); var desc by mutableStateOf("")
  var quiz by mutableStateOf(false); var email by mutableStateOf("DO_NOT_COLLECT")
  var link by mutableStateOf("")
  val cards = mutableStateListOf<Card>()
  private var pending: ((String) -> Unit)? = null

  private val consent = registerForActivityResult(StartIntentSenderForResult()) { r ->
    runCatching { Identity.getAuthorizationClient(this).getAuthorizationResultFromIntent(r.data).accessToken!! }
      .onSuccess { run(it) }.onFailure { busy = false; message = "Đăng nhập thất bại: ${it.message}" }
  }
  private fun run(t: String) { token = t; val job = pending ?: return; pending = null
    thread { val r = runCatching { job(t) }; runOnUiThread { busy = false; r.onFailure { message = it.message } } } }

  fun api(job: (String) -> Unit) {
    busy = true; pending = job
    val scopes = listOf("forms.body", "forms.responses.readonly", "drive.metadata.readonly").map { Scope("https://www.googleapis.com/auth/$it") }
    Identity.getAuthorizationClient(this).authorize(AuthorizationRequest.builder().setRequestedScopes(scopes).build())
      .addOnSuccessListener { if (it.hasResolution()) consent.launch(IntentSenderRequest.Builder(it.pendingIntent!!.intentSender).build()) else run(it.accessToken!!) }
      .addOnFailureListener { busy = false; message = "Lỗi đăng nhập: ${it.message}" }
  }

  fun list() = api { t ->
    val r = http(t, "https://www.googleapis.com/drive/v3/files?q=mimeType%3D'application%2Fvnd.google-apps.form'%20and%20trashed%3Dfalse&orderBy=modifiedTime%20desc&pageSize=100")
    runOnUiThread { forms = r.optJSONArray("files").objects() }
  }
  private fun show(f: JSONObject) {
    val info = f.getJSONObject("info"); formTitle = info.optString("title"); desc = info.optString("description")
    quiz = f.optJSONObject("settings")?.optJSONObject("quizSettings")?.optBoolean("isQuiz") == true
    email = f.optJSONObject("settings")?.optString("emailCollectionType").orEmpty().ifEmpty { "DO_NOT_COLLECT" }
    link = f.optString("responderUri"); formId = f.getString("formId")
    cards.clear(); cards.addAll(f.optJSONArray("items").objects().map { Card(it) }); editing = true
  }
  fun open(id: String) = api { t -> val f = http(t, "$FORMS/$id"); runOnUiThread { show(f) } }
  fun blank() { formId = null; formTitle = "Biểu mẫu không có tiêu đề"; desc = ""; quiz = false; email = "DO_NOT_COLLECT"; link = ""; cards.clear(); editing = true }

  /* Nhập JSON: đang soạn form thì thêm câu hỏi vào cuối, ở màn hình chính thì tạo form mới; sau đó tự lưu */
  private fun import(uri: Uri) {
    runCatching {
      val s = JSONObject(contentResolver.openInputStream(uri)!!.bufferedReader().readText().removePrefix("\uFEFF"))
      val items = s.getJSONArray("items").objects().map { Card(toItem(it)) }
      if (!editing) { blank(); formTitle = s.optString("title", formTitle); desc = s.optString("description") }
      quiz = quiz || s.optBoolean("quiz"); cards.addAll(items)
    }.onSuccess { store() }.onFailure { message = "JSON không hợp lệ: ${it.message}" }
  }

  fun store() { val items = cards.map { it.json }
    api { t -> val id = save(t, formId, formTitle, desc, quiz, email, items); runOnUiThread { formId = id }
      val f = http(t, "$FORMS/$id"); runOnUiThread { show(f); message = "Đã lưu" } } }

  fun responses() = api { t ->
    val f = http(t, "$FORMS/$formId")
    val names = mutableMapOf<String, String>()
    f.optJSONArray("items").objects().forEach { i ->
      i.optJSONObject("questionItem")?.let { names[it.getJSONObject("question").getString("questionId")] = i.optString("title") }
      i.optJSONObject("questionGroupItem")?.optJSONArray("questions").objects().forEach { names[it.getString("questionId")] = i.optString("title") + " / " + it.getJSONObject("rowQuestion").optString("title") }
    }
    val all = mutableListOf<JSONObject>(); var page = ""
    do { val r = http(t, "$FORMS/$formId/responses?pageToken=$page"); all += r.optJSONArray("responses").objects(); page = r.optString("nextPageToken") } while (page.isNotEmpty())
    val text = "${all.size} câu trả lời\n" + all.joinToString("") { r ->
      "\n— ${r.optString("respondentEmail")} ${r.optString("lastSubmittedTime")}" + (if (quiz) " · ${r.optDouble("totalScore", 0.0)} điểm" else "") + "\n" +
      r.optJSONObject("answers")?.let { a -> a.keys().asSequence().joinToString("\n") { k -> "${names[k]}: " + a.getJSONObject(k).optJSONObject("textAnswers")?.optJSONArray("answers").objects().joinToString { it.optString("value") } } }.orEmpty() + "\n" }
    runOnUiThread { message = text }
  }

  override fun onCreate(b: Bundle?) {
    super.onCreate(b)
    setContent {
      val dark = isSystemInDarkTheme(); val ctx = LocalContext.current
      val colors = if (android.os.Build.VERSION.SDK_INT >= 31) { if (dark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx) } else if (dark) darkColorScheme() else lightColorScheme()
      MaterialTheme(colors) { App() }
    }
  }

  @OptIn(ExperimentalMaterial3Api::class)
  @Composable fun App() {
    val pick = rememberLauncherForActivityResult(OpenDocument()) { it?.let { u -> import(u) } }
    BackHandler(editing) { editing = false }
    Scaffold(topBar = { TopAppBar(title = { Text(if (editing) "Soạn biểu mẫu" else "Form Smart") }, actions = {
      TextButton({ pick.launch(arrayOf("application/json", "text/*", "application/octet-stream")) }, enabled = !busy) { Text("Nhập JSON") }
      if (editing) Button({ store() }, enabled = !busy) { Text("Lưu") }
    }) }, floatingActionButton = { if (token != null) ExtendedFloatingActionButton({ if (editing) cards.add(Card(toItem(obj("type" to "radio", "title" to "Câu hỏi")))) else blank() }) { Text(if (editing) "+ Câu hỏi" else "+ Form mới") } }) { pad ->
      LazyColumn(Modifier.padding(pad).imePadding().fillMaxSize(), contentPadding = PaddingValues(12.dp, 8.dp, 12.dp, 96.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (busy) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        if (!editing) {
          item { Button({ list() }, enabled = !busy) { Text(if (token == null) "Đăng nhập bằng Google" else "Tải lại danh sách") } }
          items(forms) { f -> ElevatedCard(Modifier.fillMaxWidth().clickable { open(f.getString("id")) }) { Text(f.getString("name"), Modifier.padding(16.dp)) } }
        } else {
          item { ElevatedCard { Column(Modifier.padding(12.dp)) {
            Field("Tiêu đề", formTitle) { formTitle = it }; Field("Mô tả", desc) { desc = it }
            Toggle("Bài kiểm tra", quiz) { quiz = it }
            Toggle("Thu thập email (tự nhập)", email == "RESPONDER_INPUT") { email = if (it) "RESPONDER_INPUT" else "DO_NOT_COLLECT" }
            Toggle("Thu thập email đã xác minh", email == "VERIFIED") { email = if (it) "VERIFIED" else "DO_NOT_COLLECT" }
            formId?.let { id -> Row(Modifier.fillMaxWidth()) {
              TextButton({ api { t -> publish(t, id, true); runOnUiThread { message = "Đã xuất bản" } } }) { Text("Xuất bản") }
              TextButton({ api { t -> publish(t, id, false); runOnUiThread { message = "Đã ngừng nhận" } } }) { Text("Đóng") }
              TextButton({ startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, link), "Chia sẻ")) }) { Text("Chia sẻ") }
            }
            Row { TextButton({ responses() }) { Text("Câu trả lời") }
              TextButton({ startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://docs.google.com/forms/d/$id/edit"))) }) { Text("Mở trên web") } } }
          } } }
          items(cards, key = { System.identityHashCode(it) }) { Question(it) }
        }
      }
    }
    message?.let { m -> AlertDialog({ message = null }, { TextButton({ message = null }) { Text("OK") } }, text = { Text(m, Modifier.verticalScroll(rememberScrollState())) }) }
  }

  @Composable fun Field(label: String, value: String, set: (String) -> Unit) = OutlinedTextField(value, set, Modifier.fillMaxWidth(), label = { Text(label) })
  @Composable fun Toggle(label: String, on: Boolean, set: (Boolean) -> Unit) = Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) { Text(label, Modifier.weight(1f)); Switch(on, set) }
  /* giữ chữ đang gõ (kể cả dòng trống) rồi mới ghi vào JSON */
  @Composable fun Lines(label: String, start: String, set: (List<String>) -> Unit) { var s by remember { mutableStateOf(start) }
    Field(label, s) { s = it; set(it.lines().map(String::trim).filter(String::isNotEmpty)) } }

  @Composable fun Question(c: Card) = ElevatedCard { Column(Modifier.padding(12.dp)) {
    val j = c.json; val type = typeOf(j)
    var menu by remember { mutableStateOf(false) }
    Box { AssistChip({ menu = true }, { Text(TYPES[type] ?: "Chỉ xem (API không cho sửa)") })
      DropdownMenu(menu, { menu = false }) { TYPES.forEach { (k, v) -> DropdownMenuItem({ Text(v) }, {
        menu = false; if (k != type) c.json = toItem(obj("type" to k, "title" to j.optString("title"), "description" to j.optString("description"))) }) } } }
    Field("Câu hỏi / tiêu đề", j.optString("title")) { v -> c.edit { put("title", v) } }
    Field("Mô tả", j.optString("description")) { v -> c.edit { put("description", v) } }
    key(type) {
      val group = j.optJSONObject("questionGroupItem")
      val q = j.optJSONObject("questionItem")?.optJSONObject("question")
      val opts = q?.optJSONObject("choiceQuestion")?.optJSONArray("options") ?: group?.optJSONObject("grid")?.optJSONObject("columns")?.optJSONArray("options")
      if (opts != null) Lines(if (group != null) "Cột (mỗi dòng)" else "Tùy chọn (mỗi dòng, *khác = Mục khác)", opts.objects().joinToString("\n") { if (it.optBoolean("isOther")) "*khác" else it.optString("value") }) { l ->
        c.edit { val target = optJSONObject("questionItem")?.getJSONObject("question")?.getJSONObject("choiceQuestion") ?: getJSONObject("questionGroupItem").getJSONObject("grid").getJSONObject("columns")
          val prev = target.getJSONArray("options").objects()
          target.put("options", options(l.distinct().map { v -> prev.find { it.optString("value") == v } ?: v })) } }
      if (group != null) Lines("Hàng (mỗi dòng)", group.getJSONArray("questions").objects().joinToString("\n") { it.getJSONObject("rowQuestion").optString("title") }) { l ->
        c.edit { val g = getJSONObject("questionGroupItem"); val prev = g.getJSONArray("questions").objects()
          g.put("questions", arr(l.mapIndexed { i, v -> (prev.getOrNull(i)?.copy() ?: obj("required" to prev.firstOrNull()?.optBoolean("required"))).put("rowQuestion", obj("title" to v)) })) } }
      q?.optJSONObject("scaleQuestion")?.let { s -> listOf("lowLabel" to "Nhãn thấp", "highLabel" to "Nhãn cao").forEach { (k, n) -> Field(n, s.optString(k)) { v -> c.edit { getJSONObject("questionItem").getJSONObject("question").getJSONObject("scaleQuestion").put(k, v) } } }
        Lines("Mức cao nhất (2–10)", s.optInt("high").toString()) { l -> l.firstOrNull()?.toIntOrNull()?.takeIf { it in 2..10 }?.let { n -> c.edit { getJSONObject("questionItem").getJSONObject("question").getJSONObject("scaleQuestion").put("high", n) } } } }
      val media = j.optJSONObject("imageItem")?.optJSONObject("image")?.let { it to "sourceUri" } ?: j.optJSONObject("videoItem")?.optJSONObject("video")?.let { it to "youtubeUri" }
      if (media != null) Field("URL", media.first.optString(media.second)) { v -> c.edit { optJSONObject("imageItem")?.getJSONObject("image")?.put("sourceUri", v); optJSONObject("videoItem")?.getJSONObject("video")?.put("youtubeUri", v) } }
      if (q != null) {
        Toggle("Bắt buộc", q.optBoolean("required")) { v -> c.edit { getJSONObject("questionItem").getJSONObject("question").put("required", v) } }
        if (quiz) {
          val g = q.optJSONObject("grading")
          fun grade(f: JSONObject.() -> Unit) = c.edit { val x = getJSONObject("questionItem").getJSONObject("question"); x.put("grading", (x.optJSONObject("grading") ?: obj("pointValue" to 0)).apply(f)) }
          Lines("Điểm", g?.optInt("pointValue")?.toString().orEmpty()) { l -> grade { put("pointValue", l.firstOrNull()?.toIntOrNull() ?: 0) } }
          if (type in listOf("short", "radio", "checkbox", "dropdown")) Lines("Đáp án đúng (mỗi dòng)", g?.optJSONObject("correctAnswers")?.optJSONArray("answers").objects().joinToString("\n") { it.optString("value") }) { l -> grade { put("correctAnswers", obj("answers" to arr(l.map { obj("value" to it) }))) } }
        }
      }
    }
    Row { fun move(d: Int) { val i = cards.indexOf(c); if (i + d in cards.indices) cards.add(i + d, cards.removeAt(i)) }
      TextButton({ move(-1) }) { Text("↑") }; TextButton({ move(1) }) { Text("↓") }
      TextButton({ cards.add(cards.indexOf(c) + 1, Card(c.json.copy().apply { remove("itemId"); optJSONObject("questionItem")?.getJSONObject("question")?.remove("questionId"); optJSONObject("questionGroupItem")?.getJSONArray("questions").objects().forEach { it.remove("questionId") } })) }) { Text("Nhân bản") }
      TextButton({ cards.remove(c) }) { Text("Xóa") } }
  } }
}
