import com.sun.net.httpserver.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/** Servidor local do conferente. Uso: java ServidorConferente.java  (depois abra http://localhost:8080) */
public class ServidorConferente {
    public static void main(String[] args) throws Exception {
        HttpServer s = HttpServer.create(new InetSocketAddress("127.0.0.1", 8090), 0);
        s.createContext("/ping", x -> enviar(x, 200, "text/plain", "ok-motor-java"));
        s.createContext("/conferir", ServidorConferente::conferir);
        s.createContext("/", x -> {
            Path p = Path.of("index.html");
            if (Files.exists(p)) enviar(x, 200, "text/html; charset=utf-8", Files.readString(p));
            else enviar(x, 404, "text/plain; charset=utf-8", "index.html não encontrado nesta pasta");
        });
        s.start();
        System.out.println("Motor Java no ar. Abra http://localhost:8090 (Ctrl+C para parar)");
    }

    static void enviar(HttpExchange x, int code, String tipo, String corpo) throws IOException {
        byte[] b = corpo.getBytes(StandardCharsets.UTF_8);
        x.getResponseHeaders().set("Content-Type", tipo);
        x.sendResponseHeaders(code, b.length);
        try (OutputStream o = x.getResponseBody()) { o.write(b); }
    }

    static String valor(String bloco, String chave) {
        for (String l : bloco.split("\n")) { l = l.trim(); if (l.startsWith(chave + "=")) return l.substring(chave.length() + 1); }
        return "";
    }

    static String esc(String t) { return t.replace("\\", "\\\\").replace("\"", "\\\""); }

    static void conferir(HttpExchange x) throws IOException {
        Path tmp = null;
        try {
            Map<String, String> q = new HashMap<>();
            for (String par : Optional.ofNullable(x.getRequestURI().getRawQuery()).orElse("").split("&")) {
                int i = par.indexOf('=');
                if (i > 0) q.put(par.substring(0, i), URLDecoder.decode(par.substring(i + 1), StandardCharsets.UTF_8));
            }
            String nome = q.getOrDefault("nome", "video");
            String ext = nome.contains(".") ? nome.substring(nome.lastIndexOf('.') + 1).toLowerCase() : "";
            tmp = Files.createTempFile("conf", "." + ext);
            Files.copy(x.getRequestBody(), tmp, StandardCopyOption.REPLACE_EXISTING);

            Process p = new ProcessBuilder("ffprobe", "-v", "error", "-show_format", "-show_streams", tmp.toString())
                    .redirectErrorStream(true).start();
            String saida = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            if (p.waitFor() != 0) { enviar(x, 500, "text/plain; charset=utf-8", "ffprobe falhou: " + saida); return; }

            String codec = "", larg = "", alt = "";
            boolean audio = false;
            for (String b : saida.split("\\[STREAM\\]")) {
                if (b.contains("codec_type=audio")) audio = true;
                if (b.contains("codec_type=video") && codec.isEmpty()) {
                    codec = valor(b, "codec_name"); larg = valor(b, "width"); alt = valor(b, "height");
                }
            }
            int f = saida.indexOf("[FORMAT]");
            double dur = Double.parseDouble(valor(f >= 0 ? saida.substring(f) : saida, "duration"));
            double mb = Files.size(tmp) / 1e6;

            List<String> exts = Arrays.asList(q.getOrDefault("ext", "").split(","));
            List<String> codecs = Arrays.asList(q.getOrDefault("codecs", "").split(","));
            double dmin = Double.parseDouble(q.getOrDefault("dmin", "0")), dmax = Double.parseDouble(q.getOrDefault("dmax", "1e9"));
            double mbMax = Double.parseDouble(q.getOrDefault("mb", "1e9"));
            String esperadoRes = q.get("w") + "x" + q.get("h");

            List<String> rows = new ArrayList<>();
            rows.add(linha("Formato", exts.contains(ext), ext, String.join("/", exts)));
            rows.add(linha("Codec de vídeo", codecs.contains(codec), codec.isEmpty() ? "sem vídeo" : codec, String.join("/", codecs)));
            rows.add(linha("Resolução", (larg + "x" + alt).equals(esperadoRes), larg + "x" + alt, esperadoRes));
            rows.add(linha("Duração", dur >= dmin && dur <= dmax, Math.round(dur) + " s", Math.round(dmin) + "–" + Math.round(dmax) + " s"));
            rows.add(linha("Peso", mb <= mbMax, String.format(Locale.US, "%.1f MB", mb), "até " + Math.round(mbMax) + " MB"));
            if ("1".equals(q.get("audio"))) rows.add(linha("Áudio presente", audio, audio ? "sim" : "não", "sim"));
            enviar(x, 200, "application/json; charset=utf-8", "[" + String.join(",", rows) + "]");
        } catch (Exception e) {
            enviar(x, 500, "text/plain; charset=utf-8", "erro: " + e);
        } finally {
            if (tmp != null) try { Files.deleteIfExists(tmp); } catch (IOException ignore) {}
        }
    }

    static String linha(String n, boolean ok, String achado, String esperado) {
        return "{\"n\":\"" + esc(n) + "\",\"st\":\"" + (ok ? "ok" : "fail") + "\",\"found\":\"" + esc(achado) + "\",\"exp\":\"" + esc(esperado) + "\"}";
    }
}
