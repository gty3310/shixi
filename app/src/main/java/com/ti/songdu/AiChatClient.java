package com.ti.songdu;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.os.Handler;
import android.os.Looper;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * AI 记遍数的网络客户端：把 AiPassPlanner 组好的请求 POST 给
 * shixi-chat 云端函数，响应原样交回主线程（解析/校验在 AiPassPlanner）。
 * 形态照知行 ChatClient（后台线程＋主线程回调），但解析任务是非流式的一问一答。
 * v2（v1.42.0）：函数侧是双模型线＋校验回喂重试，最坏耗时远超 v1 的单模型
 * 两问，读超时放宽到 90 秒，免得把还在跑的解析误判成服务异常。
 *
 * 失败口径（DESIGN.md §2）：无网、未配置（key 缺失）、函数未部署（404）、
 * 服务异常，五种状态分开报给面板转大白话——绝不假装已记。
 * 这里不出现任何模型名（模型在服务端固定），更没有任何真钥匙。
 */
public final class AiChatClient {

    public enum Failure {OFFLINE, NOT_CONFIGURED, NOT_DEPLOYED, SERVER, BAD_RESPONSE}

    public interface Callback {
        void onResponse(String responseJson);

        void onFailure(Failure failure, String friendlyMessage);
    }

    private static final ExecutorService EXEC = Executors.newCachedThreadPool();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    /** 大白话文案集中一处，面板直接展示。 */
    public static String friendly(Failure f) {
        switch (f) {
            case OFFLINE:
                return "现在没网，这句先替你留着，连上网再发一次";
            case NOT_CONFIGURED:
                return "AI 记遍数还没开通（缺配置），先用步进器记吧";
            case NOT_DEPLOYED:
                return "AI 记遍数的云端服务还没上线，先用步进器记吧";
            case BAD_RESPONSE:
                return "服务回的东西不对劲，这次先不记，麻烦再说一遍";
            case SERVER:
            default:
                return "服务暂时不可用，过一会儿再试";
        }
    }

    public static boolean isOnline(Context ctx) {
        try {
            ConnectivityManager cm = (ConnectivityManager)
                    ctx.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) return false;
            NetworkInfo ni = cm.getActiveNetworkInfo();
            return ni != null && ni.isConnected();
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * 发送一句解析请求。catalog/context 由面板按 AiPassPlanner 的口径备好；
     * 回调恒在主线程。请求发出后调用方应把这句从草稿里清掉（失败时面板
     * 负责把原话留在对话里并提示重发，不静默吞掉）。
     */
    public static void parse(Context ctx, String text, LocalDate today,
                             AiPassPlanner.Catalog catalog, List<String[]> context,
                             String stickyBookId, Callback cb) {
        final Context app = ctx.getApplicationContext();
        if (!AiChatConfig.configured()) {
            MAIN.post(() -> cb.onFailure(Failure.NOT_CONFIGURED, friendly(Failure.NOT_CONFIGURED)));
            return;
        }
        if (!isOnline(app)) {
            MAIN.post(() -> cb.onFailure(Failure.OFFLINE, friendly(Failure.OFFLINE)));
            return;
        }
        final String body = AiPassPlanner.buildRequestJson(text, today, catalog, context, stickyBookId);
        if (body == null) {
            MAIN.post(() -> cb.onFailure(Failure.BAD_RESPONSE, friendly(Failure.BAD_RESPONSE)));
            return;
        }
        post(body, cb);
    }

    /**
     * 建议通道（v1.43.0）：body 由 AiSuggestPlanner 组好（含 kind:"suggest"），
     * 与记账通道共用同一函数地址与失败口径；响应交 AiSuggestPlanner.parseResponse
     * 解析，坏响应在调用方按「无在线建议」回落本地引擎，不打扰用户。
     */
    public static void suggest(Context ctx, String body, Callback cb) {
        final Context app = ctx.getApplicationContext();
        if (!AiChatConfig.configured()) {
            MAIN.post(() -> cb.onFailure(Failure.NOT_CONFIGURED, friendly(Failure.NOT_CONFIGURED)));
            return;
        }
        if (!isOnline(app)) {
            MAIN.post(() -> cb.onFailure(Failure.OFFLINE, friendly(Failure.OFFLINE)));
            return;
        }
        if (body == null) {
            MAIN.post(() -> cb.onFailure(Failure.BAD_RESPONSE, friendly(Failure.BAD_RESPONSE)));
            return;
        }
        post(body, cb);
    }

    private static void post(final String body, final Callback cb) {
        EXEC.execute(() -> {
            HttpURLConnection con = null;
            try {
                con = (HttpURLConnection) new URL(AiChatConfig.FUNCTION_URL).openConnection();
                con.setRequestMethod("POST");
                con.setConnectTimeout(15000);
                con.setReadTimeout(90000);
                con.setDoOutput(true);
                con.setRequestProperty("Content-Type", "application/json");
                con.setRequestProperty("apikey", AiChatConfig.ANON_KEY);
                con.setRequestProperty("Authorization", "Bearer " + AiChatConfig.ANON_KEY);
                byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
                OutputStream os = con.getOutputStream();
                os.write(bytes);
                os.close();
                int code = con.getResponseCode();
                if (code == 404) {
                    MAIN.post(() -> cb.onFailure(Failure.NOT_DEPLOYED, friendly(Failure.NOT_DEPLOYED)));
                    return;
                }
                if (code < 200 || code >= 300) {
                    MAIN.post(() -> cb.onFailure(Failure.SERVER, friendly(Failure.SERVER)));
                    return;
                }
                String resp = readAll(con.getInputStream());
                MAIN.post(() -> cb.onResponse(resp));
            } catch (Exception e) {
                MAIN.post(() -> cb.onFailure(Failure.SERVER, friendly(Failure.SERVER)));
            } finally {
                if (con != null) con.disconnect();
            }
        });
    }

    private static String readAll(InputStream in) throws Exception {
        StringBuilder sb = new StringBuilder();
        BufferedReader br = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
        String line;
        while ((line = br.readLine()) != null) sb.append(line);
        br.close();
        return sb.toString();
    }

    private AiChatClient() {
    }
}
