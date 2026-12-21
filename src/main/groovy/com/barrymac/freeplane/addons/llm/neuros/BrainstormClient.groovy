package com.barrymac.freeplane.addons.llm.neuros

import groovy.json.JsonOutput
import groovy.json.JsonSlurper
import org.freeplane.core.util.LogUtils

/**
 * Freeplane client of the shared council Branchburst op engine
 * (/api/atlas/brainstorm/*). Submits typed ops (createChild/updateTitle/tombstone)
 * with idempotency keys and per-entity CAS (expectedVersion), runs Ctrl+Alt+G
 * expand bursts, and consumes the live SSE op stream — so map-native brainstorming
 * lands in the SAME op log the swarm and web console share.
 *
 * Best-effort and fail-honest: a 409 (CAS conflict) refreshes the version and
 * retries once; a 429 (rate budget) is queued-not-failed; network errors are
 * reported, never thrown into the UI. No hardcoded endpoint (ConfigKeys gateway).
 */
class BrainstormClient {

    static final String URL_KEY = 'llm.neuros.brainstormUrl'

    static class HttpResult {
        int code
        String body
    }

    /** Injectable transport for deterministic tests; defaults open real HTTP. */
    static Closure<HttpResult> httpPost = { String url, String json -> realPost(url, json) }
    static Closure<HttpResult> httpGet = { String url -> realGet(url) }

    /** A typed-op body with sane defaults (idempotency key, HUMAN actor class). */
    static Map opBody(String scope, String op, Map opts = [:]) {
        Map body = [
                scope         : scope,
                op            : op,
                actor         : opts.actor ?: 'freeplane-operator',
                actorClass    : opts.actorClass ?: 'HUMAN',
                expectedVersion: opts.expectedVersion != null ? opts.expectedVersion : 0,
                idempotencyKey: opts.idempotencyKey ?: UUID.randomUUID().toString(),
        ]
        ['parentId', 'nodeId', 'title', 'orderKey', 'afterOrderKey', 'beforeOrderKey', 'prompt', 'model'].each { k ->
            if (opts[k] != null) body[k] = opts[k]
        }
        if (opts.tags != null) body.tags = opts.tags
        return body
    }

    /** Submit one typed op. Returns the parsed result, or a conflict/rate/error map. Never throws. */
    static Map submitOp(String seamUrl, Map body) {
        if (!seamUrl?.trim()) return [ok: false, error: 'no brainstorm URL configured']
        try {
            HttpResult r = httpPost(base(seamUrl) + '/api/atlas/brainstorm/ops', JsonOutput.toJson(body))
            return interpret(r)
        } catch (Exception problem) {
            LogUtils.info("BrainstormClient: op skipped (${problem.message})")
            return [ok: false, error: problem.message]
        }
    }

    /** CAS refresh-retry: on a 409, retry once with the server's currentVersion. */
    static Map submitOpWithRetry(String seamUrl, Map body) {
        Map result = submitOp(seamUrl, body)
        if (result.conflict && result.currentVersion != null) {
            Map retry = new HashMap(body)
            retry.expectedVersion = result.currentVersion
            return submitOp(seamUrl, retry)
        }
        return result
    }

    /** Ctrl+Alt+G expand burst: 3-4 tagged child ideas committed atomically. */
    static Map expandBurst(String seamUrl, Map body) {
        if (!seamUrl?.trim()) return [ok: false, error: 'no brainstorm URL configured']
        try {
            Map payload = [actorClass: 'HUMAN', actor: 'freeplane-operator',
                           idempotencyKey: UUID.randomUUID().toString()] + body
            HttpResult r = httpPost(base(seamUrl) + '/api/atlas/brainstorm/expand', JsonOutput.toJson(payload))
            return interpret(r)
        } catch (Exception problem) {
            LogUtils.info("BrainstormClient: expand skipped (${problem.message})")
            return [ok: false, error: problem.message]
        }
    }

    /** Replay the durable op log into current brainstorm state for a scope. */
    static Map fetchState(String seamUrl, String scope) {
        if (!seamUrl?.trim()) return [ok: false, error: 'no brainstorm URL configured']
        try {
            HttpResult r = httpGet(base(seamUrl) + '/api/atlas/brainstorm/state?scope=' +
                    URLEncoder.encode(scope ?: '', 'UTF-8'))
            return interpret(r)
        } catch (Exception problem) {
            return [ok: false, error: problem.message]
        }
    }

    /**
     * Parse a text/event-stream, invoking onEvent(Map) per data event. Total:
     * comment/empty/non-data lines ignored, malformed payloads skipped. The
     * caller owns the stream's lifecycle (run off the EDT for live use).
     */
    static void parseSseStream(InputStream stream, Closure onEvent) {
        stream.withReader('UTF-8') { reader ->
            String line
            while ((line = reader.readLine()) != null) {
                if (!line.startsWith('data:')) continue
                String payload = line.substring(5).trim()
                if (!payload || payload == '[DONE]') continue
                try {
                    onEvent(new JsonSlurper().parseText(payload))
                } catch (Exception ignored) {
                    // A malformed event never breaks the stream.
                }
            }
        }
    }

    /** Consume the live SSE op feed for a scope (blocking; run off the EDT). */
    static void streamOps(String seamUrl, String scope, Closure onEvent) {
        if (!seamUrl?.trim()) return
        HttpURLConnection conn = (HttpURLConnection) new URL(base(seamUrl) +
                '/api/atlas/brainstorm/stream?scope=' + URLEncoder.encode(scope ?: '', 'UTF-8')).openConnection()
        try {
            conn.connectTimeout = 4000
            conn.readTimeout = 0
            conn.setRequestProperty('Accept', 'text/event-stream')
            parseSseStream(conn.inputStream, onEvent)
        } catch (Exception problem) {
            LogUtils.info("BrainstormClient: stream ended (${problem.message})")
        } finally {
            conn.disconnect()
        }
    }

    private static Map interpret(HttpResult r) {
        Map parsed = [:]
        try {
            if (r.body?.trim()) parsed = new JsonSlurper().parseText(r.body) as Map
        } catch (Exception ignored) {
            parsed = [:]
        }
        if (r.code == 409) return [conflict: true, currentVersion: parsed.currentVersion]
        if (r.code == 429) return [rateLimited: true]
        if (r.code >= 200 && r.code < 300) return parsed + [ok: true]
        return [ok: false, code: r.code, error: parsed.error ?: "HTTP ${r.code}"]
    }

    private static String base(String seamUrl) {
        return seamUrl.trim().replaceAll('/+$', '')
    }

    private static HttpResult realPost(String url, String json) {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection()
        try {
            conn.requestMethod = 'POST'
            conn.connectTimeout = 4000
            conn.readTimeout = 8000
            conn.doOutput = true
            conn.setRequestProperty('Content-Type', 'application/json')
            conn.outputStream.withWriter('UTF-8') { it.write(json) }
            return readResult(conn)
        } finally {
            conn.disconnect()
        }
    }

    private static HttpResult realGet(String url) {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection()
        try {
            conn.connectTimeout = 4000
            conn.readTimeout = 8000
            return readResult(conn)
        } finally {
            conn.disconnect()
        }
    }

    private static HttpResult readResult(HttpURLConnection conn) {
        int code = conn.responseCode
        InputStream stream = code >= 400 ? conn.errorStream : conn.inputStream
        String body = stream ? stream.getText('UTF-8') : ''
        return new HttpResult(code: code, body: body)
    }
}
