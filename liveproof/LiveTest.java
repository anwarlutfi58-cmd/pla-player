import okhttp3.*;
import org.schabi.newpipe.extractor.NewPipe;
import org.schabi.newpipe.extractor.ServiceList;
import org.schabi.newpipe.extractor.downloader.Downloader;
import org.schabi.newpipe.extractor.downloader.Request;
import org.schabi.newpipe.extractor.downloader.Response;
import org.schabi.newpipe.extractor.localization.ContentCountry;
import org.schabi.newpipe.extractor.localization.Localization;
import org.schabi.newpipe.extractor.search.SearchExtractor;
import org.schabi.newpipe.extractor.services.youtube.linkHandler.YoutubeSearchQueryHandlerFactory;
import org.schabi.newpipe.extractor.stream.AudioStream;
import org.schabi.newpipe.extractor.stream.StreamExtractor;
import org.schabi.newpipe.extractor.stream.StreamInfoItem;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.util.*;
import java.util.concurrent.TimeUnit;

public class LiveTest {
    static class Dl extends Downloader {
        private final OkHttpClient client = new OkHttpClient.Builder()
                .connectTimeout(20, TimeUnit.SECONDS)
                .readTimeout(30, TimeUnit.SECONDS)
                .build();
        @Override public Response execute(Request request) throws IOException {
            okhttp3.Request.Builder rb = new okhttp3.Request.Builder().url(request.url());
            request.headers().forEach((k, vs) -> vs.forEach(v -> rb.addHeader(k, v)));
            byte[] data = request.dataToSend();
            String method = request.httpMethod().toUpperCase();
            switch (method) {
                case "GET": rb.get(); break;
                case "HEAD": rb.head(); break;
                case "POST": rb.post(RequestBody.create(data == null ? new byte[0] : data, null)); break;
                default: rb.method(method, data == null ? null : RequestBody.create(data, null));
            }
            try (okhttp3.Response resp = client.newCall(rb.build()).execute()) {
                ResponseBody body = resp.body();
                return new Response(resp.code(), resp.message(), resp.headers().toMultimap(),
                        body == null ? null : body.string(), resp.request().url().toString());
            }
        }
    }

    public static void main(String[] args) throws Exception {
        String query = args.length > 0 ? args[0] : "Peterpan Ada Apa Denganmu";
        NewPipe.init(new Dl(), Localization.DEFAULT, new ContentCountry("US"));
        org.schabi.newpipe.extractor.StreamingService service = NewPipe.getService(ServiceList.YouTube.getServiceId());

        SearchExtractor search = service.getSearchExtractor(
                service.getSearchQHFactory().fromQuery(query,
                        Collections.singletonList(YoutubeSearchQueryHandlerFactory.VIDEOS), ""));
        search.fetchPage();
        List<StreamInfoItem> items = new ArrayList<>();
        for (Object o : search.getInitialPage().getItems()) {
            if (o instanceof StreamInfoItem) items.add((StreamInfoItem) o);
        }
        System.out.println("SEARCH_QUERY=" + query);
        System.out.println("SEARCH_RESULTS=" + items.size());
        for (int i = 0; i < Math.min(5, items.size()); i++) {
            StreamInfoItem it = items.get(i);
            System.out.println("RESULT_" + (i + 1) + "=" + it.getName() + " | " + it.getUploaderName() + " | " + it.getDuration() + "s");
        }
        if (items.isEmpty()) throw new IllegalStateException("No search results");

        StreamInfoItem first = items.get(0);
        String audioUrl = null;
        long bestBitrate = -1;
        try {
            StreamExtractor stream = service.getStreamExtractor(first.getUrl());
            stream.fetchPage();
            System.out.println("VIDEO_TITLE=" + stream.getName());
            System.out.println("VIDEO_DURATION_SEC=" + stream.getLength());
            List<AudioStream> audios = stream.getAudioStreams();
            System.out.println("AUDIO_STREAMS=" + audios.size());
            AudioStream best = null;
            for (AudioStream a : audios) {
                System.out.println("AUDIO_OPTION=" + a.getFormat() + " bitrate=" + a.getBitrate() + " codec=" + a.getCodec());
                if (best == null || a.getBitrate() > best.getBitrate()) best = a;
            }
            if (best == null) throw new IllegalStateException("No audio streams");
            audioUrl = best.getContent();
            bestBitrate = best.getBitrate();
            System.out.println("STREAM_SOURCE=NewPipeExtractor");
            System.out.println("BEST_AUDIO=" + best.getFormat() + " bitrate=" + best.getBitrate());
        } catch (Exception extractorError) {
            // Fallback path, same as the app: Invidious adaptiveFormats.
            System.out.println("STREAM_SOURCE=InvidiousFallback (extractor error: " + extractorError.getMessage() + ")");
            String vid = first.getUrl().split("v=")[1].split("&")[0];
            String[] instances = {"https://yt.chocolatemoo53.com", "https://inv.nadeko.net", "https://invidious.nerdvpn.de"};
            Exception last = null;
            for (String base : instances) {
                try {
                    okhttp3.Request rq = new okhttp3.Request.Builder()
                            .url(base + "/api/v1/videos/" + vid + "?fields=title,lengthSeconds,adaptiveFormats")
                            .header("User-Agent", "PLA Player LiveProof").build();
                    try (okhttp3.Response rp = new OkHttpClient().newCall(rq).execute()) {
                        if (!rp.isSuccessful()) throw new IllegalStateException("HTTP " + rp.code());
                        org.json.JSONObject json = new org.json.JSONObject(rp.body().string());
                        System.out.println("VIDEO_TITLE=" + json.optString("title"));
                        System.out.println("VIDEO_DURATION_SEC=" + json.optLong("lengthSeconds"));
                        org.json.JSONArray fmts = json.getJSONArray("adaptiveFormats");
                        int count = 0;
                        for (int i = 0; i < fmts.length(); i++) {
                            org.json.JSONObject f = fmts.getJSONObject(i);
                            if (!f.optString("type").startsWith("audio")) continue;
                            count++;
                            long br = f.optLong("bitrate", 0);
                            System.out.println("AUDIO_OPTION=" + f.optString("container") + " bitrate=" + br + " codec=" + f.optString("encoding"));
                            if (br > bestBitrate) {
                                bestBitrate = br;
                                java.net.URL gu = new java.net.URL(f.optString("url"));
                                // googlevideo URLs are bound to the instance IP: fetch via the instance proxy host.
                                audioUrl = "https://" + new java.net.URL(base).getHost() + gu.getPath() + "?" + gu.getQuery();
                            }
                        }
                        System.out.println("AUDIO_STREAMS=" + count);
                        if (audioUrl != null) break;
                    }
                } catch (Exception e) { last = e; }
            }
            if (audioUrl == null) throw new IllegalStateException("Fallback also failed", last);
            System.out.println("BEST_AUDIO bitrate=" + bestBitrate);
        }

        // Range-request proof: the audio URL must actually serve audio bytes.
        OkHttpClient http = new OkHttpClient();
        okhttp3.Request req = new okhttp3.Request.Builder().url(audioUrl)
                .header("Range", "bytes=0-1023").build();
        try (okhttp3.Response resp = http.newCall(req).execute()) {
            ResponseBody body = resp.body();
            byte[] bytes = body == null ? new byte[0] : body.bytes();
            System.out.println("STREAM_HTTP_CODE=" + resp.code());
            System.out.println("STREAM_CONTENT_TYPE=" + resp.header("Content-Type"));
            System.out.println("STREAM_BYTES_READ=" + bytes.length);
            if (!resp.isSuccessful() || bytes.length == 0) throw new IllegalStateException("Stream URL did not serve bytes");
        }
        System.out.println("LIVE_TEST=PASS");
    }
}
