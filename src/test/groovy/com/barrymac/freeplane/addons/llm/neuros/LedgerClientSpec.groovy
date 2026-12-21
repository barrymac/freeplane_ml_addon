package com.barrymac.freeplane.addons.llm.neuros

import spock.lang.Specification
import spock.lang.Subject
import spock.lang.TempDir

@Subject([LedgerClient, WriteBack])
class LedgerClientSpec extends Specification {

    @TempDir
    File root

    private ConfirmCandidate maria() {
        def c = new ConfirmCandidate(id: 'maria', canonical: 'Maria Silva', proposedType: 'judge')
        c.status = 'merged'
        c.mergeTarget = 'Maria de Fátima Silva Carvalho'
        c.decision = 'merge'
        c.variants << new ConfirmCandidate.Variant(name: 'Maria Silva', sourceClass: 'official-header', sourceId: 'doc-1', weight: 0.95)
        c.variants << new ConfirmCandidate.Variant(name: 'Maria Fache', sourceClass: 'transcript', sourceId: 'doc-2', weight: 0.2)
        c.excludedVariants = ['Maria Fache'] as Set
        return c
    }

    def "decisionBody carries the cross-surface contract (freeplane, attested, dryRun false)"() {
        when:
        Map body = LedgerClient.decisionBody(maria(), 'legalease', 'sys:hohfeldian-v1', 'barrymac')

        then:
        body.kind == 'confirm-entity'
        body.sourceSurface == 'freeplane'
        body.dryRun == false
        body.attested == true
        body.attestedBy == 'barrymac'
        body.scope == 'legalease'
        body.ontology == 'sys:hohfeldian-v1'
        body.decision == 'merge'
        body.mergeTarget == 'Maria de Fátima Silva Carvalho'
        body.confidence == 0.95d
        body.excludedVariants == ['Maria Fache']
        body.variants.size() == 2
    }

    def "postDecision returns true on 2xx and false on refusal, never throwing"() {
        given:
        def original = LedgerClient.httpPost
        Map body = LedgerClient.decisionBody(maria(), 's', 'sys:x-v1', 'barrymac')

        when:
        LedgerClient.httpPost = { String url, String json -> code }
        boolean result = LedgerClient.postDecision('http://seam.test', body)

        then:
        result == expected

        cleanup:
        LedgerClient.httpPost = original

        where:
        code | expected
        201  | true
        200  | true
        400  | false
        500  | false
    }

    def "postDecision swallows a network error and reports false"() {
        given:
        def original = LedgerClient.httpPost
        LedgerClient.httpPost = { String url, String json -> throw new IOException('connection refused') }
        Map body = LedgerClient.decisionBody(maria(), 's', 'sys:x-v1', 'barrymac')

        when:
        boolean result = LedgerClient.postDecision('http://seam.test', body)

        then:
        noExceptionThrown()
        !result

        cleanup:
        LedgerClient.httpPost = original
    }

    def "postDecision is a no-op without a url, scope or ontology"() {
        given:
        Map body = LedgerClient.decisionBody(maria(), 's', 'sys:x-v1', 'barrymac')

        expect:
        !LedgerClient.postDecision(null, body)
        !LedgerClient.postDecision('  ', body)
        !LedgerClient.postDecision('http://seam.test', LedgerClient.decisionBody(maria(), '', 'sys:x-v1', 'b'))
        !LedgerClient.postDecision('http://seam.test', LedgerClient.decisionBody(maria(), 's', '', 'b'))
    }

    def "ontologyFromHandshake reads the declared ontology, never a guessed default"() {
        given:
        File surface = new File(root, 'surface')
        surface.mkdirs()
        new File(surface, 'handshake').text = '{"mountOntologyId":"sys:software-v1"}'

        expect:
        LedgerClient.ontologyFromHandshake(surface) == 'sys:software-v1'
        LedgerClient.ontologyFromHandshake(new File(root, 'missing')) == null
    }

    def "WriteBack.postLedger counts posted decisions and is a no-op when unconfigured"() {
        given:
        def original = LedgerClient.httpPost
        LedgerClient.httpPost = { String url, String json -> 201 }

        expect:
        WriteBack.postLedger([maria()], 'http://seam.test', 's', 'sys:x-v1', 'barrymac') == 1
        WriteBack.postLedger([maria()], '', 's', 'sys:x-v1', 'barrymac') == 0
        WriteBack.postLedger([maria()], 'http://seam.test', 's', '', 'barrymac') == 0

        cleanup:
        LedgerClient.httpPost = original
    }

    def "a ledger failure never fails the local write path"() {
        given:
        def original = LedgerClient.httpPost
        LedgerClient.httpPost = { String url, String json -> throw new IOException('offline') }

        when:
        int posted = WriteBack.postLedger([maria()], 'http://seam.test', 's', 'sys:x-v1', 'barrymac')

        then:
        noExceptionThrown()
        posted == 0

        cleanup:
        LedgerClient.httpPost = original
    }
}
