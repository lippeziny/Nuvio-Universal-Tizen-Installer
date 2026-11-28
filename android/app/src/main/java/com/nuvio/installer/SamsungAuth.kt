package com.nuvio.installer

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeout
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder

/** waitForSamsungAccessInfo: local callback server on port 4794 receiving the Samsung OAuth redirect. */
class SamsungAuthServer(private val emit: Emit = { _, _ -> }) {
    companion object {
        private const val MAX_HEADER_BYTES = 64 * 1024
        private const val MAX_BODY_BYTES = 1024 * 1024

        const val AUTH_URL = "https://account.samsung.com/mobile/account/check.do?serviceID=v285zxnl3h&actionID=StartOAuth2&accessToken=Y&redirect_uri=http://localhost:4794/signin/callback"

        fun query(s: String): Map<String, String> {
            val out = LinkedHashMap<String, String>()
            for (pair in s.split('&')) {
                if (pair.isEmpty()) continue
                val kv = pair.split('=', limit = 2).map { try { URLDecoder.decode(it, "UTF-8") } catch (_: Exception) { it } }
                if (kv[0].isNotEmpty() && kv[0] !in out) out[kv[0]] = kv.getOrElse(1) { "" }
            }
            return out
        }

        /** parseSamsungAccessInfo: JSON object or query string. */
        fun parseAccessInfo(raw: String?): Map<String, String>? {
            val value = raw?.trim().orEmpty()
            if (value.isEmpty()) return null
            try {
                val obj = parseJson(value)
                if (obj is Map<*, *>) return obj.asMap().mapValues { it.value.str() }
            } catch (_: Exception) {}
            return query(value).takeIf { it.isNotEmpty() }
        }

        fun hasAccessInfo(info: Map<String, String>?): Boolean {
            val token = info?.get("access_token") ?: info?.get("accessToken")
            val userId = info?.get("userId") ?: info?.get("user_id")
            return !token.isNullOrBlank() && !userId.isNullOrBlank()
        }

        fun extract(target: String, body: String): Map<String, String>? {
            val q = query(target.substringAfter('?', ""))
            parseAccessInfo(q["code"] ?: q["accessInfo"])?.takeIf(::hasAccessInfo)?.let { return it }
            if (hasAccessInfo(q)) return q

            // TizenBrew sends the Samsung JSON in a URL-encoded form field named "code".
            val form = query(body)
            parseAccessInfo(form["code"] ?: form["accessInfo"])?.takeIf(::hasAccessInfo)?.let { return it }
            if (hasAccessInfo(form)) return form

            // Some providers may return the access object directly as JSON.
            return parseAccessInfo(body)?.takeIf(::hasAccessInfo)
        }

        fun page(done: Boolean): String = """<!doctype html>
<html lang="pt-BR">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<meta name="color-scheme" content="dark">
<title>Nuvio · Autorização Samsung</title>
<style>
:root{color-scheme:dark;--bg:#0b0d12;--panel:#151923;--line:#2a3140;--text:#f4f6fb;--muted:#a4adbd;--accent:#7c9cff;--good:#42d69b}
*{box-sizing:border-box}
body{margin:0;min-height:100vh;padding:24px;display:grid;place-items:center;background:radial-gradient(ellipse at 15% 5%,#1b2940 0,transparent 42%),var(--bg);font:16px/1.55 system-ui,-apple-system,"Segoe UI",sans-serif;color:var(--text)}
main{width:min(680px,100%);padding:clamp(24px,5vw,42px);border:1px solid var(--line);border-radius:24px;background:rgba(21,25,35,.96);box-shadow:0 24px 80px #0008}
.brand{display:flex;align-items:center;gap:10px;margin-bottom:28px;color:var(--muted);font-size:12px;font-weight:800;letter-spacing:.14em;text-transform:uppercase}
.mark{width:10px;height:10px;border-radius:50%;background:var(--accent);box-shadow:0 0 20px #7c9cffaa}
.status{display:inline-flex;padding:6px 11px;border:1px solid #7c9cff55;border-radius:99px;background:#7c9cff12;color:#b9caff;font-size:13px;font-weight:700}
.status.success{border-color:#42d69b66;background:#42d69b14;color:var(--good)}
h1{margin:18px 0 12px;font-size:clamp(30px,6vw,46px);line-height:1.05;letter-spacing:-.04em}
p{color:var(--muted);margin:12px 0}
ol{padding-left:22px;color:var(--muted)}
li{padding:3px 0}
label{display:block;margin:24px 0 8px;font-weight:700}
textarea{display:block;width:100%;min-height:190px;resize:vertical;padding:14px;border:1px solid var(--line);border-radius:12px;background:#0d1119;color:var(--text);font:13px/1.5 ui-monospace,SFMono-Regular,Consolas,monospace;outline:none}
textarea:focus{border-color:var(--accent);box-shadow:0 0 0 3px #7c9cff22}
button{width:100%;margin-top:14px;padding:14px 18px;border:0;border-radius:12px;background:var(--accent);color:#101625;font-size:15px;font-weight:800;cursor:pointer}
button:disabled{opacity:.55;cursor:wait}
#message{min-height:24px;margin-top:14px;color:var(--muted);overflow-wrap:anywhere}
.foot{margin-top:24px;padding-top:18px;border-top:1px solid var(--line);font-size:13px}
.hidden{display:none!important}
</style>
</head>
<body>
<main>
<div class="brand"><span class="mark"></span>Nuvio Universal Installer</div>
<div id="status" class="status">\${if (done) "Autorização recebida" else "Aguardando os dados da Samsung"}</div>
<h1 id="title">\${if (done) "Login Samsung concluído" else "Finalize a autorização Samsung"}</h1>
<p id="intro">\${if (done) "Os dados foram recebidos. Volte ao aplicativo Nuvio; a criação do certificado continuará nele." else "Depois de entrar na sua conta Samsung, copie o JSON completo da resposta de autorização e cole no campo abaixo."}</p>
<div id="instructions"\${if (done) " class=\\"hidden\\"" else ""}>
<ol>
<li>Conclua o login da Samsung na aba aberta.</li>
<li>Copie todo o JSON de resposta que contém <strong>access_token</strong> e <strong>userId</strong>.</li>
<li>Cole o JSON abaixo e toque em <strong>Enviar autorização</strong>.</li>
</ol>
<form id="auth-form">
<label for="access-info">JSON de autorização Samsung</label>
<textarea id="access-info" spellcheck="false" autocapitalize="off" autocomplete="off" placeholder='{"access_token":"...","userId":"...","inputEmailID":"..."}' required></textarea>
<button id="submit" type="submit">Enviar autorização</button>
</form>
</div>
<p id="message" role="status" aria-live="polite"></p>
<div class="foot">O JSON é processado localmente pelo instalador e não é exibido nos registros do aplicativo. Não compartilhe esse conteúdo com ninguém.</div>
</main>
<script>
(function(){
 const form=document.getElementById("auth-form");
 if(!form)return;
 const input=document.getElementById("access-info");
 const button=document.getElementById("submit");
 const message=document.getElementById("message");
 const status=document.getElementById("status");
 const title=document.getElementById("title");
 const intro=document.getElementById("intro");
 const instructions=document.getElementById("instructions");
 form.addEventListener("submit",async function(event){
  event.preventDefault();
  const raw=input.value.trim();
  if(!raw){message.textContent="Cole o JSON recebido da Samsung.";return;}
  let data;
  try{data=JSON.parse(raw);}catch(_){message.textContent="O conteúdo não é um JSON válido. Copie novamente a resposta completa.";return;}
  if(!data||typeof data!=="object"||Array.isArray(data)){
   message.textContent="A resposta precisa ser um objeto JSON.";return;
  }
  if(!(data.access_token||data.accessToken)||!(data.userId||data.user_id)){
   message.textContent="O JSON precisa conter access_token (ou accessToken) e userId.";return;
  }
  button.disabled=true;
  message.textContent="Enviando os dados ao Nuvio...";
  try{
   const payload=new URLSearchParams();
   payload.set("code",JSON.stringify(data));
   const response=await fetch("/",{
    method:"POST",
    headers:{"Content-Type":"application/x-www-form-urlencoded;charset=UTF-8"},
    body:payload.toString()
   });
   const responseText=await response.text();
   if(!response.ok)throw new Error(responseText||"O servidor local recusou os dados.");
   status.textContent="Autorização recebida";
   status.className="status success";
   title.textContent="Login Samsung concluído";
   intro.textContent="Os dados foram recebidos. Volte ao aplicativo Nuvio; a criação do certificado continuará nele.";
   instructions.classList.add("hidden");
   message.textContent="Tudo certo. Você já pode voltar ao aplicativo.";
  }catch(error){
   message.textContent="Não foi possível enviar: "+(error&&error.message?error.message:"erro desconhecido");
   button.disabled=false;
  }
 });
})();
</script>
</body>
</html>"""
    }

    private val result = CompletableDeferred<Map<String, String>>()
    private val servers = mutableListOf<ServerSocket>()

    /** Listens on IPv4 and IPv6 loopback (browsers may resolve localhost to either), then opens the login. */
    suspend fun wait(onListening: () -> Unit): Map<String, String> {
        for (address in listOf("127.0.0.1", "::1")) {
            try {
                val server = ServerSocket(4794, 16, InetAddress.getByName(address)).apply { reuseAddress = true }
                servers.add(server)
                Thread({ acceptLoop(server) }, "nuvio-samsung-auth").apply { isDaemon = true }.start()
            } catch (_: Exception) {}
        }
        if (servers.isEmpty()) throw InstallerError("Unable to open the local Samsung server on port 4794: address in use")
        try {
            onListening()
            return withTimeout(5 * 60 * 1000L) { result.await() }
        } catch (_: kotlinx.coroutines.TimeoutCancellationException) {
            throw InstallerError("Samsung login timed out. Try the installation again and complete the login within 5 minutes.")
        } finally {
            Thread { Thread.sleep(1000); close() }.start()
        }
    }

    fun close() = servers.forEach { try { it.close() } catch (_: Exception) {} }

    private fun acceptLoop(server: ServerSocket) {
        while (!server.isClosed) {
            val socket = try { server.accept() } catch (_: Exception) { return }
            Thread({ handle(socket) }, "nuvio-samsung-auth-client").apply { isDaemon = true }.start()
        }
    }

    /**
     * Read an HTTP header block without consuming bytes from the request body.
     * Samsung's callback is a form POST; browsers may frame it with either
     * Content-Length or Transfer-Encoding: chunked.
     */
    private fun readHeaderBlock(input: java.io.InputStream): ByteArray? {
        val out = ByteArrayOutputStream()
        var state = 0
        while (out.size() < MAX_HEADER_BYTES) {
            val b = input.read()
            if (b < 0) return if (out.size() == 0) null else throw EOFException("Incomplete HTTP headers")
            out.write(b)
            state = when (state) {
                0 -> if (b == 13) 1 else 0
                1 -> when (b) { 10 -> 2; 13 -> 1; else -> 0 }
                2 -> if (b == 13) 3 else 0
                3 -> when (b) { 10 -> 4; 13 -> 1; else -> 0 }
                else -> 4
            }
            if (state == 4) return out.toByteArray()
        }
        throw InstallerError("Samsung callback sent oversized HTTP headers.")
    }

    private fun readExactly(input: java.io.InputStream, count: Int): ByteArray {
        if (count < 0 || count > MAX_BODY_BYTES) throw InstallerError("Samsung callback body is too large.")
        val out = ByteArrayOutputStream(count)
        val buffer = ByteArray(minOf(8192, maxOf(1, count)))
        while (out.size() < count) {
            val n = input.read(buffer, 0, minOf(buffer.size, count - out.size()))
            if (n < 0) throw EOFException("Incomplete Samsung callback body")
            if (n > 0) out.write(buffer, 0, n)
        }
        return out.toByteArray()
    }

    private fun readCrlfLine(input: java.io.InputStream, maxBytes: Int = 8192): String {
        val out = ByteArrayOutputStream()
        var previous = -1
        while (out.size() <= maxBytes) {
            val b = input.read()
            if (b < 0) throw EOFException("Incomplete chunked Samsung callback body")
            if (previous == 13 && b == 10) {
                return String(out.toByteArray(), Charsets.US_ASCII)
            }
            if (previous >= 0) out.write(previous)
            previous = b
        }
        throw InstallerError("Samsung callback contains an oversized HTTP line.")
    }

    private fun readChunkedBody(input: java.io.InputStream): ByteArray {
        val out = ByteArrayOutputStream()
        while (true) {
            val line = readCrlfLine(input)
            val sizeText = line.substringBefore(';').trim()
            val size = sizeText.toLongOrNull(16)
                ?: throw InstallerError("Samsung callback sent an invalid chunk size.")
            if (size == 0L) {
                // Consume optional trailer headers and their terminating blank line.
                while (readCrlfLine(input).isNotEmpty()) { /* trailers are not used */ }
                break
            }
            if (size > (MAX_BODY_BYTES - out.size()).toLong()) {
                throw InstallerError("Samsung callback body is too large.")
            }
            out.write(readExactly(input, size.toInt()))
            if (input.read() != 13 || input.read() != 10) {
                throw InstallerError("Samsung callback sent an invalid chunk terminator.")
            }
        }
        return out.toByteArray()
    }

    private fun handle(socket: Socket) {
        try {
            socket.use { client ->
                client.soTimeout = 15_000
                val input = client.getInputStream()
                val headerBytes = readHeaderBlock(input) ?: return@use
                val headerText = String(headerBytes, 0, headerBytes.size - 4, Charsets.ISO_8859_1)
                val lines = headerText.split("\r\n")
                val requestLine = lines.firstOrNull().orEmpty().split(' ', limit = 3)
                val method = requestLine.getOrElse(0) { "GET" }.uppercase()
                val target = requestLine.getOrElse(1) { "/" }
                val headers = LinkedHashMap<String, String>()
                for (line in lines.drop(1)) {
                    val colon = line.indexOf(':')
                    if (colon > 0) headers[line.substring(0, colon).trim().lowercase()] = line.substring(colon + 1).trim()
                }

                if (headers["expect"].orEmpty().contains("100-continue", ignoreCase = true)) {
                    client.getOutputStream().apply {
                        write("HTTP/1.1 100 Continue\r\n\r\n".toByteArray(Charsets.US_ASCII))
                        flush()
                    }
                }

                val transferEncoding = headers["transfer-encoding"].orEmpty()
                val bodyBytes = when {
                    transferEncoding.split(',').any { it.trim().equals("chunked", ignoreCase = true) } ->
                        readChunkedBody(input)
                    else -> {
                        val length = headers["content-length"]?.toLongOrNull() ?: 0L
                        if (length > MAX_BODY_BYTES) throw InstallerError("Samsung callback body is too large.")
                        readExactly(input, length.toInt())
                    }
                }
                val body = String(bodyBytes, Charsets.UTF_8)
                val info = when (method) {
                    "GET" -> extract(target, "")
                    "POST" -> extract(target, body)
                    else -> null
                }
                val ok = hasAccessInfo(info)
                val path = target.substringBefore('?').substringBefore('#')
                val framing = if (transferEncoding.isNotBlank()) transferEncoding else "content-length"
                emit(
                    if (ok) "success" else "info",
                    "Samsung callback received: " + method + " " + path + " (" + bodyBytes.size +
                        " bytes, " + framing + ", content-type=" +
                        headers["content-type"].orEmpty().ifEmpty { "unspecified" } + ")."
                )

                val status: String
                val contentType: String
                val responseBody: ByteArray
                when {
                    method == "GET" -> {
                        status = "200 OK"
                        contentType = "text/html; charset=utf-8"
                        responseBody = page(ok).toByteArray(Charsets.UTF_8)
                    }
                    method == "POST" && ok -> {
                        status = "200 OK"
                        contentType = "text/html; charset=utf-8"
                        responseBody = page(true).toByteArray(Charsets.UTF_8)
                    }
                    method == "POST" -> {
                        status = "400 Bad Request"
                        contentType = "text/plain; charset=utf-8"
                        responseBody = "JSON inválido: informe access_token e userId da resposta Samsung.".toByteArray(Charsets.UTF_8)
                        emit("warning", "Samsung authorization form was submitted without a valid access token and userId.")
                    }
                    else -> {
                        status = "405 Method Not Allowed"
                        contentType = "text/plain; charset=utf-8"
                        responseBody = "Method not allowed".toByteArray(Charsets.UTF_8)
                    }
                }

                client.getOutputStream().apply {
                    write(
                        ("HTTP/1.1 " + status + "\r\n" +
                            "Content-Type: " + contentType + "\r\n" +
                            "Content-Length: " + responseBody.size + "\r\n" +
                            "Cache-Control: no-store\r\n" +
                            "X-Content-Type-Options: nosniff\r\n" +
                            "Connection: close\r\n\r\n").toByteArray(Charsets.US_ASCII)
                    )
                    write(responseBody)
                    flush()
                }
                if (ok && info != null) {
                    result.complete(info)
                    emit("success", "Samsung authorization data accepted. Returning to Nuvio to create the certificate.")
                }
            }
        } catch (error: Exception) {
            emit("warning", "Could not process Samsung callback: " + errorMessage(error))
        }
    }
}
