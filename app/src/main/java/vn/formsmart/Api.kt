package vn.formsmart

import org.json.*
import java.net.*

const val FORMS = "https://forms.googleapis.com/v1/forms"

fun obj(vararg p: Pair<String, Any?>) = JSONObject().apply { p.forEach { put(it.first, it.second) } }
fun arr(l: List<Any>) = JSONArray(l)
fun JSONArray?.objects() = if (this == null) emptyList() else (0 until length()).map { getJSONObject(it) }
fun JSONObject.copy() = JSONObject(toString())

fun http(token: String, url: String, body: JSONObject? = null): JSONObject {
  val c = URL(url).openConnection() as HttpURLConnection
  c.setRequestProperty("Authorization", "Bearer $token")
  if (body != null) {
    c.requestMethod = "POST"; c.doOutput = true
    c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
    c.outputStream.use { it.write(body.toString().toByteArray()) }
  }
  val ok = c.responseCode in 200..299
  val text = (if (ok) c.inputStream else c.errorStream)?.bufferedReader()?.readText().orEmpty()
  if (!ok) error("HTTP ${c.responseCode}: $text")
  return if (text.isBlank()) JSONObject() else JSONObject(text)
}

val TYPES = linkedMapOf("short" to "Trả lời ngắn", "paragraph" to "Đoạn", "radio" to "Trắc nghiệm",
  "checkbox" to "Hộp kiểm", "dropdown" to "Menu thả xuống", "scale" to "Phạm vi tuyến tính",
  "rating" to "Xếp hạng", "date" to "Ngày", "time" to "Giờ", "radio_grid" to "Lưới trắc nghiệm",
  "checkbox_grid" to "Lưới hộp kiểm", "section" to "Phần mới", "text" to "Tiêu đề & mô tả",
  "image" to "Hình ảnh", "video" to "Video YouTube")

fun typeOf(i: JSONObject): String {
  val q = i.optJSONObject("questionItem")?.optJSONObject("question")
  return when {
    q?.has("choiceQuestion") == true -> when (q.getJSONObject("choiceQuestion").optString("type")) { "CHECKBOX" -> "checkbox"; "DROP_DOWN" -> "dropdown"; else -> "radio" }
    q?.has("textQuestion") == true -> if (q.getJSONObject("textQuestion").optBoolean("paragraph")) "paragraph" else "short"
    q?.has("scaleQuestion") == true -> "scale"
    q?.has("ratingQuestion") == true -> "rating"
    q?.has("dateQuestion") == true -> "date"
    q?.has("timeQuestion") == true -> "time"
    i.has("questionGroupItem") -> if (i.getJSONObject("questionGroupItem").optJSONObject("grid")?.optJSONObject("columns")?.optString("type") == "CHECKBOX") "checkbox_grid" else "radio_grid"
    i.has("pageBreakItem") -> "section"
    i.has("textItem") -> "text"
    i.has("imageItem") -> "image"
    i.has("videoItem") -> "video"
    else -> "khác"
  }
}

fun options(values: List<Any>) = arr(values.map { v ->
  if (v is JSONObject) v else if (v == "*khác") obj("isOther" to true) else obj("value" to v.toString()) })

/** JSON rút gọn -> Item của Forms API */
fun toItem(s: JSONObject): JSONObject {
  val type = s.optString("type", "short")
  require(type in TYPES) { "Loại không hỗ trợ: $type" }
  val item = obj("title" to s.optString("title"), "description" to s.optString("description"))
  fun list(k: String, d: List<Any>) = s.optJSONArray(k)?.let { a -> (0 until a.length()).map { a.get(it) } } ?: d
  val url = s.optString("url")
  when (type) {
    "section" -> item.put("pageBreakItem", JSONObject())
    "text" -> item.put("textItem", JSONObject())
    "image" -> item.put("imageItem", obj("image" to obj("sourceUri" to url)))
    "video" -> item.put("videoItem", obj("video" to obj("youtubeUri" to url)))
    "radio_grid", "checkbox_grid" -> item.put("questionGroupItem", obj(
      "questions" to arr(list("rows", listOf("Hàng 1")).map { obj("required" to s.optBoolean("required"), "rowQuestion" to obj("title" to it.toString())) }),
      "grid" to obj("columns" to obj("type" to if (type == "radio_grid") "RADIO" else "CHECKBOX", "options" to options(list("options", listOf("Cột 1")))))))
    else -> {
      val q = obj("required" to s.optBoolean("required"))
      when (type) {
        "short", "paragraph" -> q.put("textQuestion", obj("paragraph" to (type == "paragraph")))
        "scale" -> q.put("scaleQuestion", obj("low" to s.optInt("low", 1), "high" to s.optInt("high", 5), "lowLabel" to s.optString("lowLabel"), "highLabel" to s.optString("highLabel")))
        "rating" -> q.put("ratingQuestion", obj("ratingScaleLevel" to s.optInt("high", 5), "iconType" to s.optString("icon", "STAR")))
        "date" -> q.put("dateQuestion", obj("includeYear" to true))
        "time" -> q.put("timeQuestion", JSONObject())
        else -> q.put("choiceQuestion", obj("type" to mapOf("radio" to "RADIO", "checkbox" to "CHECKBOX", "dropdown" to "DROP_DOWN")[type], "options" to options(list("options", listOf("Tùy chọn 1")))))
      }
      if (s.has("points")) {
        val g = obj("pointValue" to s.getInt("points"))
        if (s.has("answer")) g.put("correctAnswers", obj("answers" to arr((s.optJSONArray("answer")?.let { a -> (0 until a.length()).map { a.getString(it) } } ?: listOf(s.getString("answer"))).map { obj("value" to it) })))
        s.optString("feedback").takeIf { it.isNotEmpty() }?.let { g.put("generalFeedback", obj("text" to it)) }
        q.put("grading", g)
      }
      item.put("questionItem", obj("question" to q))
    }
  }
  return item
}

/* Ảnh tải về chỉ có contentUri, khi ghi lại API cần sourceUri */
private fun fix(v: Any?) {
  if (v is JSONObject) { if (v.has("contentUri")) v.put("sourceUri", v.remove("contentUri")); v.keys().asSequence().toList().forEach { fix(v.get(it)) } }
  if (v is JSONArray) (0 until v.length()).forEach { fix(v.get(it)) }
}

/** Lưu form, giữ nguyên itemId/questionId để không mất liên kết câu trả lời */
fun save(token: String, id: String?, title: String, desc: String, quiz: Boolean, email: String, items: List<JSONObject>): String {
  val formId = id ?: http(token, FORMS, obj("info" to obj("title" to title, "documentTitle" to title))).getString("formId")
  val old = http(token, "$FORMS/$formId").optJSONArray("items").objects()
  val req = mutableListOf<JSONObject>()
  req += obj("updateFormInfo" to obj("info" to obj("title" to title, "description" to desc), "updateMask" to "title,description"))
  req += obj("updateSettings" to obj("settings" to obj("quizSettings" to obj("isQuiz" to quiz), "emailCollectionType" to email), "updateMask" to "quizSettings.isQuiz,emailCollectionType"))
  val keep = items.map { it.optString("itemId") }.toSet()
  val server = old.toMutableList()
  for (i in server.indices.reversed()) if (server[i].getString("itemId") !in keep) {
    req += obj("deleteItem" to obj("location" to obj("index" to i))); server.removeAt(i)
  }
  items.forEachIndexed { i, src ->
    val item = src.copy()
    if (!quiz) item.optJSONObject("questionItem")?.optJSONObject("question")?.remove("grading")
    val j = server.indexOfFirst { item.has("itemId") && it.getString("itemId") == item.getString("itemId") }
    if (j < 0) {
      item.remove("itemId"); fix(item)
      req += obj("createItem" to obj("item" to item, "location" to obj("index" to i)))
      server.add(i, obj("itemId" to "new$i"))
    } else {
      if (j != i) { req += obj("moveItem" to obj("originalLocation" to obj("index" to j), "newLocation" to obj("index" to i))); server.add(i, server.removeAt(j)) }
      if (item.toString() != server[i].toString()) { fix(item); req += obj("updateItem" to obj("item" to item, "location" to obj("index" to i), "updateMask" to "*")) }
    }
  }
  try { http(token, "$FORMS/$formId:batchUpdate", obj("requests" to arr(req))) }
  catch (e: Exception) { if (id == null) error("Đã tạo form trống $formId nhưng ghi nội dung lỗi: ${e.message}"); throw e }
  return formId
}

fun publish(token: String, id: String, on: Boolean) = http(token, "$FORMS/$id:setPublishSettings", obj(
  "publishSettings" to obj("publishState" to obj("isPublished" to on, "isAcceptingResponses" to on)), "updateMask" to "publishState"))
