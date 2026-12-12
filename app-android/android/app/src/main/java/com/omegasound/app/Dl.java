package com.omegasound.app;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import okhttp3.OkHttpClient;
import okhttp3.RequestBody;
import okhttp3.ResponseBody;

import org.schabi.newpipe.extractor.downloader.Downloader;
import org.schabi.newpipe.extractor.downloader.Request;
import org.schabi.newpipe.extractor.downloader.Response;
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException;

/** Conexión a internet que usa NewPipeExtractor (igual que la app NewPipe). */
public final class Dl extends Downloader {
    public static final String UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:153.0) Gecko/20100101 Firefox/153.0";

    static final OkHttpClient CLIENT = new OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build();

    @Override
    public Response execute(final Request request) throws IOException, ReCaptchaException {
        RequestBody body = null;
        final byte[] data = request.dataToSend();
        if (data != null) {
            body = RequestBody.create(data);
        }
        final okhttp3.Request.Builder b = new okhttp3.Request.Builder()
                .method(request.httpMethod(), body)
                .url(request.url())
                .addHeader("User-Agent", UA);
        for (final Map.Entry<String, List<String>> e : request.headers().entrySet()) {
            b.removeHeader(e.getKey());
            for (final String v : e.getValue()) {
                b.addHeader(e.getKey(), v);
            }
        }
        try (okhttp3.Response r = CLIENT.newCall(b.build()).execute()) {
            if (r.code() == 429) {
                throw new ReCaptchaException("reCaptcha", request.url());
            }
            String text = null;
            final ResponseBody rb = r.body();
            if (rb != null) {
                text = rb.string();
            }
            return new Response(r.code(), r.message(), r.headers().toMultimap(), text,
                    r.request().url().toString());
        }
    }
}
