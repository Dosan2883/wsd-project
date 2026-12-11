package com.gamenews.common.http;

import java.net.http.*;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.concurrent.*;

/** 리다이렉트 금지, 본문 상한, 전체 수신 제한 및 제한된 재시도를 공통 적용한다. */
public final class ExternalHttpSupport {
    public static class FetchException extends RuntimeException {
        public FetchException(String message) { super(message); }
    }
    @FunctionalInterface public interface Permit extends AutoCloseable { @Override void close(); }
    @FunctionalInterface public interface Gate { Permit enter() throws InterruptedException; }
    @FunctionalInterface public interface Pause { void sleep(long millis) throws InterruptedException; }

    private final HttpClient http;
    private final int timeoutMs;
    private final int maxRetries;
    private final int maxBytes;
    private final Pause pause;
    private final ConcurrentMap<String, Instant> retryNotBefore = new ConcurrentHashMap<>();

    public ExternalHttpSupport(int timeoutMs, int maxRetries, int maxBytes) {
        this(timeoutMs, maxRetries, maxBytes, Thread::sleep);
    }
    public ExternalHttpSupport(int timeoutMs, int maxRetries, int maxBytes, Pause pause) {
        this(HttpClient.newBuilder().connectTimeout(Duration.ofMillis(timeoutMs))
            .followRedirects(HttpClient.Redirect.NEVER).build(), timeoutMs, maxRetries, maxBytes, pause);
    }
    public ExternalHttpSupport(HttpClient http, int timeoutMs, int maxRetries, int maxBytes) {
        this(http, timeoutMs, maxRetries, maxBytes, Thread::sleep);
    }
    public ExternalHttpSupport(HttpClient http, int timeoutMs, int maxRetries, int maxBytes, Pause pause) {
        this.timeoutMs = timeoutMs;
        this.maxRetries = Math.min(2, Math.max(0, maxRetries));
        this.maxBytes = maxBytes;
        this.pause = pause;
        this.http = http;
    }
    public HttpResponse<byte[]> send(HttpRequest request) { return send(request, () -> () -> {}); }
    public HttpResponse<byte[]> send(HttpRequest request, Gate gate) {
        return send(request, gate, maxRetries, maxBytes);
    }
    public HttpResponse<byte[]> send(HttpRequest request, Gate gate, int retries, int bodyLimit) {
        String host = request.uri().getHost() == null ? "" : request.uri().getHost().toLowerCase(Locale.ROOT);
        int timeout = request.timeout().map(value -> (int) Math.min(Integer.MAX_VALUE, Math.max(1, value.toMillis())))
            .orElse(timeoutMs);
        int attempts = Math.min(2, Math.max(0, retries));
        Instant ownCooldownUntil = null;
        checkCooldown(host, ownCooldownUntil);
        for (int attempt = 0; attempt <= attempts; attempt++) {
            CompletableFuture<HttpResponse<byte[]>> future = null;
            try {
                HttpResponse<byte[]> response;
                try (var permit = gate.enter()) {
                    checkCooldown(host, ownCooldownUntil);
                    future = http.sendAsync(request, info -> new LimitedResponseBody(bodyLimit));
                    try { response = future.get(timeout, TimeUnit.MILLISECONDS); }
                    catch (InterruptedException | TimeoutException | ExecutionException error) {
                        future.cancel(true);
                        throw error;
                    }
                }
                int status = response.statusCode();
                if (status != 429 && (status < 500 || status > 599)) return response;
                long delay = retryDelay(response, attempt);
                if (status == 429) {
                    Instant now = Instant.now();
                    Instant until = delay > Duration.ofDays(365).toMillis() ? Instant.MAX : now.plusMillis(delay);
                    retryNotBefore.merge(host, until, (current, next) -> current.isAfter(next) ? current : next);
                    ownCooldownUntil = until;
                }
                if (attempt == attempts || delay > 30000) throw new FetchException("외부 서버 HTTP " + status + " 오류로 동기화에 실패했습니다.");
                pause.sleep(delay);
            } catch (InterruptedException error) {
                if (future != null) future.cancel(true);
                Thread.currentThread().interrupt();
                throw new FetchException("외부 서버 요청이 중단되었습니다.");
            } catch (TimeoutException | ExecutionException error) {
                if (future != null) future.cancel(true);
                if (attempt == attempts) throw new FetchException(error instanceof TimeoutException
                    ? "외부 서버 요청 시간이 초과되었습니다." : "외부 서버 연결 또는 응답 수신에 실패했습니다.");
                try { pause.sleep(250L << attempt); }
                catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new FetchException("외부 서버 재시도가 중단되었습니다.");
                }
            }
        }
        throw new FetchException("외부 서버 요청에 실패했습니다.");
    }
    private void checkCooldown(String host, Instant ownCooldownUntil) {
        Instant retryAt = retryNotBefore.get(host);
        if (retryAt != null && Instant.now().isBefore(retryAt) && !retryAt.equals(ownCooldownUntil)) {
            throw new FetchException("외부 서버 요청 제한으로 동기화를 잠시 보류합니다.");
        }
    }
    private static long retryDelay(HttpResponse<?> response, int attempt) {
        String header = response.headers().firstValue("Retry-After").orElse("");
        try {
            return Math.max(0, Math.min(Long.parseLong(header), Long.MAX_VALUE / 1000L)) * 1000L;
        } catch (NumberFormatException ignored) {
            try {
                return Math.max(0, Duration.between(Instant.now(),
                    ZonedDateTime.parse(header, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant()).toMillis());
            } catch (DateTimeException | ArithmeticException invalid) {
                return 250L << attempt;
            }
        }
    }
}
