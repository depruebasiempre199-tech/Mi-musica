package com.omegasound.app;

import android.content.Context;
import android.net.Uri;

import com.getcapacitor.JSArray;
import com.getcapacitor.JSObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import okhttp3.RequestBody;
import okhttp3.ResponseBody;

import org.schabi.newpipe.extractor.Image;
import org.schabi.newpipe.extractor.MediaFormat;
import org.schabi.newpipe.extractor.NewPipe;
import org.schabi.newpipe.extractor.ServiceList;
import org.schabi.newpipe.extractor.StreamingService;
import org.schabi.newpipe.extractor.kiosk.KioskExtractor;
import org.schabi.newpipe.extractor.localization.ContentCountry;
import org.schabi.newpipe.extractor.localization.Localization;
import org.schabi.newpipe.extractor.search.SearchInfo;
import org.schabi.newpipe.extractor.services.youtube.ItagItem;
import org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper;
import org.schabi.newpipe.extractor.services.youtube.linkHandler.YoutubeSearchQueryHandlerFactory;
import org.schabi.newpipe.extractor.stream.AudioStream;
import org.schabi.newpipe.extractor.stream.AudioTrackType;
import org.schabi.newpipe.extractor.stream.DeliveryMethod;
import org.schabi.newpipe.extractor.stream.StreamInfo;
import org.schabi.newpipe.extractor.stream.StreamInfoItem;

/** YouTube sin anuncios ni clave, con NewPipeExtractor. */
final class Yt {
    private static boolean inited;
    private static final long CHUNK = 1024L * 1024L;
    private static final long MAX_CACHE = 400L * 1024L * 1024L;

    private Yt() { }

    static synchronized void init() {
        if (!inited) {
            NewPipe.init(new Dl(), new Localization("es", "GT"), new ContentCountry("GT"));
            inited = true;
        }
    }

    private static StreamingService yt() {
        return ServiceList.YouTube;
    }

    private static String cleanArtist(final String a) {
        if (a == null) {
            return "";
        }
        return a.replaceAll("\\s*-\\s*Topic$", "").replaceAll("VEVO$", "").trim();
    }

    private static String bestImage(final List<Image> imgs) {
        if (imgs == null || imgs.isEmpty()) {
            return "";
        }
        Image best = null;
        for (final Image i : imgs) {
            if (best == null || (i.getHeight() > best.getHeight() && i.getHeight() <= 720)) {
                best = i;
            }
        }
        return best == null ? "" : best.getUrl();
    }

    private static JSArray collect(final List<?> items) {
        final JSArray out = new JSArray();
        for (final Object o : items) {
            if (!(o instanceof StreamInfoItem)) {
                continue;
            }
            final StreamInfoItem s = (StreamInfoItem) o;
            try {
                final String id = yt().getStreamLHFactory().getId(s.getUrl());
                final JSObject j = new JSObject();
                j.put("id", id);
                j.put("title", s.getName());
                j.put("artist", cleanArtist(s.getUploaderName()));
                j.put("image", bestImage(s.getThumbnails()));
                j.put("duration", Math.max(0, s.getDuration()));
                out.put(j);
            } catch (final Exception ignored) {
                // se salta lo que no se pueda leer
            }
        }
        return out;
    }

    static JSArray search(final String q) throws Exception {
        init();
        JSArray out = new JSArray();
        try {
            out = collect(SearchInfo.getInfo(yt(), yt().getSearchQHFactory().fromQuery(q,
                    Collections.singletonList(YoutubeSearchQueryHandlerFactory.MUSIC_SONGS), ""))
                    .getRelatedItems());
        } catch (final Exception ignored) {
            // si falla YouTube Music, se usa la búsqueda normal
        }
        if (out.length() == 0) {
            out = collect(SearchInfo.getInfo(yt(), yt().getSearchQHFactory().fromQuery(q,
                    Collections.singletonList(YoutubeSearchQueryHandlerFactory.VIDEOS), ""))
                    .getRelatedItems());
        }
        return out;
    }

    static JSArray trending() throws Exception {
        init();
        try {
            final KioskExtractor<?> ex = yt().getKioskList().getExtractorById("trending_music", null);
            ex.fetchPage();
            final JSArray a = collect(ex.getInitialPage().getItems());
            if (a.length() > 0) {
                return a;
            }
        } catch (final Exception ignored) {
            // respaldo abajo
        }
        return search("top canciones Guatemala");
    }

    /** Descarga el audio (o usa el que ya está guardado) y devuelve la ruta del archivo. */
    static String audio(final Context ctx, final String id) throws Exception {
        if (id == null || !id.matches("[A-Za-z0-9_-]{6,20}")) {
            throw new IOException("id inválido");
        }
        final File dir = new File(ctx.getCacheDir(), "yt");
        if (!dir.exists() && !dir.mkdirs()) {
            throw new IOException("sin espacio");
        }
        for (final String ext : new String[] {"m4a", "webm"}) {
            final File f = new File(dir, id + "." + ext);
            if (f.exists() && f.length() > 20000) {
                f.setLastModified(System.currentTimeMillis());
                return f.getAbsolutePath();
            }
        }
        init();
        final StreamInfo info = StreamInfo.getInfo(yt(), "https://www.youtube.com/watch?v=" + id);
        AudioStream best = pick(info.getAudioStreams(), true);
        if (best == null) {
            best = pick(info.getAudioStreams(), false);
        }
        if (best == null) {
            throw new IOException("Este video no tiene audio disponible");
        }
        final String ext = best.getFormat() == MediaFormat.WEBMA ? "webm" : "m4a";
        final File out = new File(dir, id + "." + ext);
        final File tmp = new File(dir, id + ".part");
        long len = -1;
        final ItagItem itag = best.getItagItem();
        if (itag != null) {
            len = itag.getContentLength();
        }
        if (len <= 0) {
            try {
                final String c = Uri.parse(best.getContent()).getQueryParameter("clen");
                if (c != null) {
                    len = Long.parseLong(c);
                }
            } catch (final Exception ignored) { }
        }
        fetch(best.getContent(), len, tmp);
        if (!tmp.renameTo(out)) {
            throw new IOException("no se pudo guardar");
        }
        trim(dir);
        return out.getAbsolutePath();
    }

    private static AudioStream pick(final List<AudioStream> list, final boolean originalOnly) {
        AudioStream best = null;
        int bestScore = Integer.MIN_VALUE;
        for (final AudioStream a : list) {
            if (a.getDeliveryMethod() != DeliveryMethod.PROGRESSIVE_HTTP || !a.isUrl()) {
                continue;
            }
            final AudioTrackType tt = a.getAudioTrackType();
            if (originalOnly && tt != null && tt != AudioTrackType.ORIGINAL) {
                continue;
            }
            final int score = (a.getFormat() == MediaFormat.M4A ? 1_000_000 : 0)
                    + Math.max(0, a.getAverageBitrate());
            if (score > bestScore) {
                bestScore = score;
                best = a;
            }
        }
        return best;
    }

    /** Baja el archivo por pedazos, como lo hace NewPipe, para que YouTube no lo frene. */
    private static void fetch(final String url, final long len, final File tmp) throws IOException {
        final boolean web = YoutubeParsingHelper.isWebStreamingUrl(url);
        final String ua = YoutubeParsingHelper.isVisionOsStreamingUrl(url)
                ? YoutubeParsingHelper.getVisionOsUserAgent(null) : Dl.UA;
        final byte[] postBody = new byte[] {0x78, 0};
        long pos = 0;
        int rn = 1;
        try (FileOutputStream fo = new FileOutputStream(tmp)) {
            for (int guard = 0; guard < 400; guard++) {
                final long end = len > 0 ? Math.min(pos + CHUNK, len) - 1 : pos + CHUNK - 1;
                final String u = url + "&range=" + pos + "-" + end + "&rn=" + (rn++);
                final okhttp3.Request.Builder b = new okhttp3.Request.Builder()
                        .url(u)
                        .post(RequestBody.create(postBody))
                        .header("User-Agent", ua)
                        .header("Accept-Encoding", "identity");
                if (web) {
                    b.header("Origin", "https://www.youtube.com")
                            .header("Referer", "https://www.youtube.com/")
                            .header("Sec-Fetch-Dest", "empty")
                            .header("Sec-Fetch-Mode", "cors")
                            .header("Sec-Fetch-Site", "cross-site");
                }
                try (okhttp3.Response r = Dl.CLIENT.newCall(b.build()).execute()) {
                    if (!r.isSuccessful()) {
                        throw new IOException("YouTube respondió " + r.code());
                    }
                    final ResponseBody body = r.body();
                    final byte[] data = body == null ? new byte[0] : body.bytes();
                    fo.write(data);
                    pos += data.length;
                    if (data.length == 0 || (len > 0 && pos >= len)
                            || (len <= 0 && data.length < CHUNK)) {
                        break;
                    }
                }
            }
        } catch (final IOException e) {
            tmp.delete();
            throw e;
        }
        if (pos < 20000) {
            tmp.delete();
            throw new IOException("Audio vacío");
        }
    }

    /** Mantiene el caché de YouTube por debajo de 400 MB, borrando lo más viejo. */
    private static void trim(final File dir) {
        final File[] files = dir.listFiles();
        if (files == null) {
            return;
        }
        long total = 0;
        for (final File f : files) {
            total += f.length();
        }
        if (total <= MAX_CACHE) {
            return;
        }
        Arrays.sort(files, (a, b) -> Long.compare(a.lastModified(), b.lastModified()));
        for (final File f : files) {
            if (total <= MAX_CACHE) {
                break;
            }
            total -= f.length();
            f.delete();
        }
    }
}
