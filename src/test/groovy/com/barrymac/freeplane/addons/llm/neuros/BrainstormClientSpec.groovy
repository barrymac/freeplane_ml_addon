package com.barrymac.freeplane.addons.llm.neuros

import spock.lang.Specification
import spock.lang.Subject

@Subject(BrainstormClient)
class BrainstormClientSpec extends Specification {

    def originalPost = BrainstormClient.httpPost
    def originalGet = BrainstormClient.httpGet

    def cleanup() {
        BrainstormClient.httpPost = originalPost
        BrainstormClient.httpGet = originalGet
    }

    private static BrainstormClient.HttpResult res(int code, String body) {
        new BrainstormClient.HttpResult(code: code, body: body)
    }

    def "opBody carries idempotency, HUMAN actor class and a default expectedVersion"() {
        when:
        Map body = BrainstormClient.opBody('scope-x', 'createChild', [parentId: 'p1', title: 'An idea'])

        then:
        body.scope == 'scope-x'
        body.op == 'createChild'
        body.parentId == 'p1'
        body.title == 'An idea'
        body.actorClass == 'HUMAN'
        body.expectedVersion == 0
        body.idempotencyKey
    }

    def "submitOp returns the parsed result on 2xx"() {
        given:
        BrainstormClient.httpPost = { String url, String json -> res(201, '{"nodeId":"n1","resultingVersion":1}') }

        when:
        Map r = BrainstormClient.submitOp('http://seam.test', BrainstormClient.opBody('s', 'createChild', [parentId: 'p']))

        then:
        r.ok
        r.nodeId == 'n1'
        r.resultingVersion == 1
    }

    def "submitOp surfaces a 409 CAS conflict with currentVersion, and retry uses it"() {
        given:
        List<Integer> seenVersions = []
        BrainstormClient.httpPost = { String url, String json ->
            Map sent = new groovy.json.JsonSlurper().parseText(json) as Map
            seenVersions << (sent.expectedVersion as Integer)
            seenVersions.size() == 1 ? res(409, '{"currentVersion":7}') : res(201, '{"nodeId":"n1","resultingVersion":8}')
        }

        when:
        Map r = BrainstormClient.submitOpWithRetry('http://seam.test',
                BrainstormClient.opBody('s', 'updateTitle', [nodeId: 'n1', title: 'T', expectedVersion: 3]))

        then:
        r.ok
        r.resultingVersion == 8
        seenVersions == [3, 7]
    }

    def "submitOp reports a 429 rate budget as queued, not failed"() {
        given:
        BrainstormClient.httpPost = { String url, String json -> res(429, '{"error":"rate budget"}') }

        when:
        Map r = BrainstormClient.submitOp('http://seam.test', BrainstormClient.opBody('s', 'createChild', [parentId: 'p']))

        then:
        r.rateLimited
        !r.ok
    }

    def "submitOp swallows a network error and is a no-op without a URL"() {
        given:
        BrainstormClient.httpPost = { String url, String json -> throw new IOException('offline') }

        when:
        Map offline = BrainstormClient.submitOp('http://seam.test', BrainstormClient.opBody('s', 'createChild', [:]))
        Map unconfigured = BrainstormClient.submitOp('', BrainstormClient.opBody('s', 'createChild', [:]))

        then:
        noExceptionThrown()
        !offline.ok
        !unconfigured.ok
    }

    def "expandBurst posts to the expand route and returns the burst result"() {
        given:
        String seenUrl = null
        BrainstormClient.httpPost = { String url, String json -> seenUrl = url; res(201, '{"nodes":[{"parentId":"p1","title":"Idea"}]}') }

        when:
        Map r = BrainstormClient.expandBurst('http://seam.test', [scope: 's', parentId: 'p1', parentTitle: 'Parent', count: 3])

        then:
        r.ok
        seenUrl.endsWith('/api/atlas/brainstorm/expand')
        r.nodes.size() == 1
    }

    def "fetchState replays the op log for a scope"() {
        given:
        BrainstormClient.httpGet = { String url -> res(200, '{"scope":"s","seq":4,"nodes":[]}') }

        when:
        Map r = BrainstormClient.fetchState('http://seam.test', 's')

        then:
        r.ok
        r.seq == 4
    }

    def "parseSseStream invokes onEvent per valid data event and skips noise"() {
        given:
        String sse = ': comment\n\ndata: {"op":"createChild","nodeId":"n1"}\n\ndata: not-json\ndata: {"op":"tombstone","nodeId":"n2"}\n\n'
        List events = []

        when:
        BrainstormClient.parseSseStream(new ByteArrayInputStream(sse.getBytes('UTF-8')), { events << it })

        then:
        events.size() == 2
        events[0].op == 'createChild'
        events[1].op == 'tombstone'
    }
}
