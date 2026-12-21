package com.barrymac.freeplane.addons.llm.neuros

import groovy.json.JsonOutput
import groovy.json.JsonSlurper
import org.freeplane.core.util.LogUtils

/**
 * Posts attested confirmation decisions to the shared council maintenance ledger
 * (POST /api/atlas/maintenance/write, sourceSurface=freeplane) so a decision made
 * in Freeplane lands in the SAME durable audit trail as a console decision.
 *
 * Local-first and best-effort: the local card write always happens first; this
 * post never blocks or fails it. With no ledger URL configured the plugin stays
 * local-only (no hardcoded endpoint — fail-loud doctrine). Any network error is
 * swallowed and reported honestly, never thrown to the caller.
 */
class LedgerClient {

    static final String LEDGER_URL_KEY = 'llm.neuros.ledgerUrl'
    static final String SOURCE_SURFACE = 'freeplane'

    /** Injectable transport for deterministic tests; default opens a real HTTP POST. */
    static Closure<Integer> httpPost = { String url, String json -> realPost(url, json) }

    /** The maintenance-write body for one attested candidate (cross-surface contract). */
    static Map decisionBody(ConfirmCandidate candidate, String scope, String ontology, String attestedBy) {
        Map body = [
                kind          : 'confirm-entity',
                scope         : scope,
                ontology      : ontology,
                dryRun        : false,
                attested      : true,
                attestedBy    : attestedBy ?: '',
                decision      : candidate.decision ?: 'confirm',
                canonical     : candidate.canonical,
                proposedType  : candidate.proposedType,
                variants      : candidate.variants.collect { v ->
                    [name: v.name, sourceClass: v.sourceClass, sourceId: v.sourceId, weight: v.weight]
                },
                excludedVariants: (candidate.excludedVariants ?: []) as List,
                confidence    : candidate.strongest(),
                sourceSurface : SOURCE_SURFACE,
        ]
        if (candidate.mergeTarget) body.mergeTarget = candidate.mergeTarget
        return body
    }

    /** Best-effort post: true on 2xx, false otherwise; NEVER throws. */
    static boolean postDecision(String seamUrl, Map body) {
        if (!seamUrl?.trim() || !body?.scope || !body?.ontology) return false
        try {
            String url = seamUrl.trim().replaceAll('/+$', '') + '/api/atlas/maintenance/write'
            int code = httpPost(url, JsonOutput.toJson(body))
            return code >= 200 && code < 300
        } catch (Exception problem) {
            LogUtils.info("LedgerClient: ledger post skipped (${problem.message})")
            return false
        }
    }

    /** Read the mount's declared ontology from its handshake (no guessed default). */
    static String ontologyFromHandshake(File surfaceRoot) {
        try {
            File handshake = new File(surfaceRoot, 'handshake')
            if (!handshake.isFile()) return null
            def parsed = new JsonSlurper().parseText(handshake.getText('UTF-8'))
            String ontology = parsed?.mountOntologyId
            return ontology?.trim() ?: null
        } catch (Exception ignored) {
            return null
        }
    }

    private static int realPost(String url, String json) {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection()
        try {
            conn.requestMethod = 'POST'
            conn.connectTimeout = 4000
            conn.readTimeout = 6000
            conn.doOutput = true
            conn.setRequestProperty('Content-Type', 'application/json')
            conn.outputStream.withWriter('UTF-8') { it.write(json) }
            return conn.responseCode
        } finally {
            conn.disconnect()
        }
    }
}
