package si.lukabencina.kilometrina.data

import com.fasterxml.jackson.core.JsonFactory
import com.fasterxml.jackson.core.JsonParser
import com.fasterxml.jackson.core.JsonToken
import org.json.JSONArray
import org.json.JSONObject
import java.io.*
import java.nio.file.Files
import java.util.Base64

/** Private, short-lived payloads belong to the preview. The selected URI is never reopened on confirmation. */
internal class BackupPreview(
    val metadata: BackupData,
    val pointCount: Int,
    private val directory: File,
) : Closeable {
    val summary = metadata.summary(pointCount)

    suspend fun insertPayloads(dao: TripDao) {
        DataInputStream(File(directory, "points").inputStream().buffered()).use { input ->
            var remaining = pointCount
            while (remaining > 0) {
                val batch = List(minOf(remaining, 1000)) {
                    LocationPointEntity(input.readLong(), input.readLong(), input.readLong(),
                        input.readDouble(), input.readDouble(), input.readFloat(), input.readDouble())
                }
                dao.insertPoints(batch)
                remaining -= batch.size
            }
        }
        metadata.attachments.forEachIndexed { index, file ->
            dao.insertAttachment(file.copy(data = File(directory, "file-$index").readBytes()))
        }
    }

    override fun close() { directory.deleteRecursively() }
}

/** JSON schemas 1–7. The two large collections are never materialized as a JSON tree. */
internal object BackupStream {
    private val factory = JsonFactory().enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)

    fun preview(input: InputStream, parent: File): BackupPreview {
        val dir = Files.createTempDirectory(parent.toPath(), "preview-").toFile()
        try {
            val root = JSONObject()
            val ids = HashSet<Long>()
            val tripIds = HashSet<Long>()
            factory.createParser(input).use { parser ->
                require(parser.nextToken() == JsonToken.START_OBJECT) { "Neveljavna datoteka JSON." }
                while (parser.nextToken() == JsonToken.FIELD_NAME) {
                    val key = parser.currentName()
                    parser.nextToken()
                    when (key) {
                        "points" -> {
                            require(parser.currentToken() == JsonToken.START_ARRAY)
                            DataOutputStream(File(dir, "points").outputStream().buffered()).use { out ->
                                while (parser.nextToken() != JsonToken.END_ARRAY) {
                                    require(ids.size < MAX_POINTS) { "Preveč GPS točk." }
                                    val point = BackupCodec.pointFromJson(parser.value() as JSONObject)
                                    BackupCodec.validatePoint(point)
                                    require(ids.add(point.id)) { "Podvojena GPS točka." }
                                    tripIds.add(point.tripId)
                                    out.writeLong(point.id)
                                    out.writeLong(point.tripId)
                                    out.writeLong(point.timestamp)
                                    out.writeDouble(point.lat)
                                    out.writeDouble(point.lon)
                                    out.writeFloat(point.accuracyMeters)
                                    out.writeDouble(point.segmentMeters)
                                }
                            }
                            root.put(key, JSONArray())
                        }
                        "attachments" -> {
                            require(parser.currentToken() == JsonToken.START_ARRAY)
                            val files = JSONArray()
                            while (parser.nextToken() != JsonToken.END_ARRAY) {
                                require(files.length() < MAX_ATTACHMENTS) { "Preveč prilog." }
                                require(parser.currentToken() == JsonToken.START_OBJECT)
                                val file = JSONObject()
                                while (parser.nextToken() == JsonToken.FIELD_NAME) {
                                    val field = parser.currentName()
                                    parser.nextToken()
                                    if (field == "dataBase64") {
                                        require(parser.currentToken() == JsonToken.VALUE_STRING)
                                        File(dir, "file-${files.length()}").outputStream().buffered().use {
                                            parser.readBinaryValue(LimitedReceipt(it))
                                        }
                                        file.put(field, "")
                                    } else file.put(field, parser.value())
                                }
                                require(file.has("dataBase64")) { "Manjka vsebina priloge." }
                                files.put(file)
                            }
                            root.put(key, files)
                        }
                        "trips", "savedPlaces", "expenses" -> {
                            val limit = when (key) {
                                "trips" -> MAX_TRIPS
                                "savedPlaces" -> MAX_PLACES
                                else -> 100_000
                            }
                            root.put(key, parser.value(arrayLimit = limit))
                        }
                        "settings", "vehicles", "format", "schemaVersion", "generatedAt" -> root.put(key, parser.value())
                        else -> parser.skipChildren()
                    }
                }
                require(parser.currentToken() == JsonToken.END_OBJECT && parser.nextToken() == null)
            }
            val metadata = BackupCodec.decode(root)
            require(metadata.attachments.size == (root.optJSONArray("attachments")?.length() ?: 0))
            require(metadata.trips.map { it.id }.toSet().containsAll(tripIds)) { "GPS točka nima pripadajoče vožnje." }
            return BackupPreview(metadata, ids.size, dir)
        } catch (error: Throwable) {
            dir.deleteRecursively()
            throw error
        }
    }

    private class LimitedReceipt(private val target: OutputStream) : OutputStream() {
        private var size = 0
        override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)
        override fun write(bytes: ByteArray, off: Int, len: Int) {
            size += len
            require(size <= MAX_ATTACHMENT_BYTES) { "Priloga je večja od 10 MB." }
            target.write(bytes, off, len)
        }
    }

    private fun JsonParser.value(depth: Int = 0, arrayLimit: Int = MAX_VEHICLES): Any {
        require(depth < 8) { "Preveč ugnezdenih podatkov." }
        return when (currentToken()) {
            JsonToken.START_OBJECT -> JSONObject().also { obj ->
                while (nextToken() == JsonToken.FIELD_NAME) {
                    val field = currentName()
                    nextToken()
                    obj.put(field, value(depth + 1))
                }
            }
            JsonToken.START_ARRAY -> JSONArray().also { items ->
                while (nextToken() != JsonToken.END_ARRAY) {
                    require(items.length() < arrayLimit) { "Preveč zapisov v kopiji." }
                    items.put(value(depth + 1))
                }
            }
            JsonToken.VALUE_NULL -> JSONObject.NULL
            JsonToken.VALUE_STRING -> text
            JsonToken.VALUE_TRUE, JsonToken.VALUE_FALSE -> booleanValue
            JsonToken.VALUE_NUMBER_INT -> longValue
            JsonToken.VALUE_NUMBER_FLOAT -> decimalValue
            else -> error("Neveljaven zapis v varnostni kopiji.")
        }
    }

    suspend fun write(
        output: OutputStream,
        metadata: BackupData,
        files: List<AttachmentSummary>,
        pointsAfter: suspend (Long) -> List<LocationPointEntity>,
        copy: suspend (AttachmentSummary, OutputStream) -> Unit,
    ) {
        require(metadata.points.isEmpty() && metadata.attachments.size == files.size)
        BackupCodec.validateData(metadata)
        require(files.all { it.sizeBytes in 0L..MAX_ATTACHMENT_BYTES.toLong() }) { "Priloga je prevelika." }
        val header = BackupCodec.toJson(metadata)
        val attachments = header.remove("attachments") as JSONArray
        header.remove("points")
        val sink = output.buffered()
        fun emit(text: String) = sink.write(text.toByteArray(Charsets.UTF_8))
        emit(header.toString().dropLast(1))
        emit(",\"points\":[")
        val tripIds = metadata.trips.map { it.id }.toSet()
        var last = 0L
        var count = 0
        while (true) {
            val batch = pointsAfter(last)
            if (batch.isEmpty()) break
            for (point in batch) {
                require(point.id > last && count < MAX_POINTS) { "Preveč GPS točk ali neveljaven vrstni red." }
                BackupCodec.validatePoint(point, tripIds)
                if (count++ > 0) emit(",")
                emit(BackupCodec.pointToJson(point).toString())
                last = point.id
            }
        }
        emit("],\"attachments\":[")
        files.forEachIndexed { index, file ->
            if (index > 0) emit(",")
            val obj = attachments.getJSONObject(index)
            obj.remove("dataBase64")
            emit(obj.toString().dropLast(1))
            emit(",\"dataBase64\":\"")
            val shield = object : OutputStream() {
                override fun write(b: Int) = sink.write(b)
                override fun write(b: ByteArray, off: Int, len: Int) = sink.write(b, off, len)
            }
            Base64.getEncoder().wrap(shield).use { copy(file, it) }
            emit("\"}")
        }
        emit("]}")
        sink.flush()
    }
}
