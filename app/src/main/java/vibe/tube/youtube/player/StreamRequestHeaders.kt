package vibe.tube.youtube.player

object StreamRequestHeaders {
    private val webClients = setOf("WEB", "MWEB", "WEB_REMIX", "WEB_CREATOR", "WEB_EMBEDDED_PLAYER", "TVHTML5", "TVHTML5_SIMPLY_EMBEDDED_PLAYER")

    fun forClient(client: String?, allowCompression: Boolean = false): Map<String, String> = buildMap {
        put("Accept", "*/*")
        if (!allowCompression) put("Accept-Encoding", "identity")
        if (client?.uppercase() in webClients) {
            put("Origin", "https://www.youtube.com")
            put("Referer", "https://www.youtube.com/")
            put("Sec-Fetch-Dest", "empty")
            put("Sec-Fetch-Mode", "cors")
            put("Sec-Fetch-Site", "cross-site")
        }
    }
}
