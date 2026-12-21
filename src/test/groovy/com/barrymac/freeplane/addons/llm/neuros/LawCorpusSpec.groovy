package com.barrymac.freeplane.addons.llm.neuros

import groovy.json.JsonSlurper
import spock.lang.Specification
import spock.lang.TempDir
import spock.lang.Unroll

import java.util.regex.Pattern

/**
 * Shared Golden Law Corpus runner ([[card:f4341bc3-2639-4cc0-851b-9207502b9622]]).
 *
 * Consumes the exact transport-neutral `atlas-law-corpus/laws.json` fixture
 * minted by `f0e148d5` in `barry/agentic-council-ui` (vendored offline under
 * `src/test/resources/atlas-law-corpus/laws.json` — zero network or mount
 * dependency) so the Groovy plugin and TypeScript seam cannot drift on L1–L5.
 */
class LawCorpusSpec extends Specification {

    private static final Pattern CORPUS_MARKER = Pattern.compile(/\[\[([A-Za-z0-9_-]+):([^\]]+)\]\]/)

    @TempDir
    File scope

    def setup() {
        MeshIndex.invalidate()
    }

    def cleanup() {
        MeshIndex.invalidate()
    }

    private static Map loadCorpus() {
        InputStream stream = LawCorpusSpec.classLoader.getResourceAsStream('atlas-law-corpus/laws.json')
        assert stream != null : 'Vendored atlas-law-corpus/laws.json missing from test classpath'
        return (Map) new JsonSlurper().parse(stream, 'UTF-8')
    }

    private static List<Map> corpusCases() {
        return (List<Map>) loadCorpus().cases
    }

    private static List<MeshEdge> extractEdges(String sourceId, String content) {
        List<MeshEdge> edges = []
        if (!content) return edges
        def m = CORPUS_MARKER.matcher(content)
        while (m.find()) {
            String marker = m.group(1).toLowerCase().trim()
            String target = m.group(2).trim()
            if (!target) continue
            edges << new MeshEdge(
                    source: sourceId,
                    target: target,
                    marker: marker,
                    label: MeshVocabulary.label(marker),
                    family: MeshVocabulary.family(marker),
                    declared: MeshVocabulary.isDeclared(marker))
        }
        return edges
    }

    private static String fileNameFor(Map rec) {
        String id = rec.id as String
        String rawName = (rec.name ?: id) as String
        if (rawName.endsWith('.md') || rawName.endsWith('.puml')) {
            return new File(rawName).name
        }
        return "${id}.md"
    }

    def "vendored golden law corpus loads offline with all six stable case ids"() {
        when:
        Map corpus = loadCorpus()
        List<String> ids = ((List<Map>) corpus.cases).collect { it.id as String }

        then:
        corpus.ontology == 'sys:corpus-v1'
        ids == [
                'L1-identity-over-title',
                'L2-resolved',
                'L2-ambiguous',
                'L2-gap',
                'L4-truncation',
                'L5-degraded-content'
        ]
    }

    @Unroll
    def "golden law case #caseId (#law) holds on the plugin engine"() {
        given:
        Map tc = testCase
        List<Map> records = (List<Map>) (tc.records ?: [])
        Map expectSpec = (Map) (tc.expect ?: [:])

        expect: 'case runs offline against vendored corpus'
        tc.id == caseId

        when: 'executing the law assertion matching this fixture'
        boolean verified = false

        if (tc.law == 'L1') {
            Map pt = (Map) tc.prettyTitle
            String baseName = new File(pt.input as String).name
            assert MeshIndex.titleOf(baseName) == pt.output
            assert MeshIndex.uuidOf(baseName) != null

            records.each { Map rec ->
                File f = new File(scope, fileNameFor(rec))
                f.text = (rec.content ?: '') as String
            }
            MeshIndex idx = MeshIndex.load(scope)
            assert idx.entries.size() == records.size()
            assert idx.entries.every { it.id != null && it.title == pt.output }
            verified = true
        } else if (tc.law == 'L2') {
            // Materialize records and by-label index for shared-title disambiguation.
            Map<String, List<String>> byLabel = [:].withDefault { [] }
            Map<String, File> filesById = [:]
            records.each { Map rec ->
                String id = rec.id as String
                File f = new File(scope, "${id}.md")
                f.text = (rec.content ?: '') as String
                filesById[id] = f
                if (rec.name) {
                    byLabel[(rec.name as String).trim()] << id
                }
            }
            File labelDir = new File(scope, 'by-label')
            labelDir.mkdirs()
            byLabel.each { String label, List<String> ids ->
                new File(labelDir, label).text = ids.join('\n') + '\n'
            }

            MeshIndex idx = MeshIndex.load(scope)
            // Also index each file by its exact record id (the corpus uses synthetic ids like rec-target).
            Map rootRec = records[0]
            File rootFile = filesById[rootRec.id as String]
            def tree = new MeshDrawingSpec.FakeMap(root: new MeshDrawingSpec.FakeNode(text: 'map'))
            tree.root.map = tree
            def seedNode = new MeshDrawingSpec.FakeNode(
                    text: rootFile.name,
                    map: tree,
                    link: new MeshDrawingSpec.FakeLink(file: rootFile))
            tree.root.children << seedNode

            List<MeshEdge> edges = extractEdges(rootRec.id as String, rootRec.content as String).collect { MeshEdge e ->
                // Direct canonicalId target resolves to its file name in the scope index.
                File targetFile = filesById[e.target]
                String resolvedTarget = targetFile != null ? targetFile.name : e.target
                return new MeshEdge(
                        source: null,
                        target: resolvedTarget,
                        marker: e.marker,
                        label: e.label,
                        family: e.family,
                        declared: e.declared)
            }

            MeshDrawing drawing = MeshDrawing.draw(seedNode, idx, edges)
            def container = tree.root.children.find { it.tags.contains(MeshDrawing.CONTAINER_TAG) }

            ((List<Map>) (expectSpec.resolutions ?: [])).each { Map r ->
                String kind = r.resolution as String
                int minCount = (r.minCount ?: 1) as int
                if (kind == 'RESOLVED') {
                    assert drawing.drawn >= minCount
                    assert drawing.unresolved == 0
                    assert drawing.ambiguous == 0
                } else if (kind == 'AMBIGUOUS') {
                    assert drawing.ambiguous >= minCount
                    assert drawing.drawn == 0
                    assert container != null
                    def ambigNode = container.children.find { it.tags.contains('neurOS mesh ambiguous') }
                    assert ambigNode != null
                    assert ambigNode.children.size() >= 2
                } else if (kind == 'GAP') {
                    assert drawing.unresolved >= minCount
                    assert drawing.drawn == 0
                    assert container != null
                    assert container.children.any { it.tags.contains('neurOS mesh gap') }
                }
            }
            verified = true
        } else if (tc.law == 'L4') {
            int maxNodes = ((Map) tc.caps).maxNodes as int
            int totalRecalled = (tc.totalRecalled ?: records.size()) as int
            records.each { Map rec ->
                new File(scope, fileNameFor(rec)).text = (rec.content ?: '') as String
            }
            MeshIndex idx = MeshIndex.load(scope, maxNodes)
            assert idx.entries.size() == maxNodes
            boolean truncated = totalRecalled > idx.entries.size()
            assert truncated == (expectSpec.truncated as boolean)
            verified = true
        } else if (tc.law == 'L5') {
            Map rec = records[0]
            Throwable failure = rec.contentStatus == 'DEGRADED'
                    ? new IOException((rec.statusDetail ?: 'degraded') as String)
                    : null
            String state = ScopeHealth.classify(0, failure)
            assert state == ScopeHealth.DEGRADED
            assert state != ScopeHealth.EMPTY
            assert !ScopeHealth.describe(state).contains('real absence')
            verified = true
        }

        then:
        verified

        where:
        testCase << corpusCases()
        caseId = testCase.id
        law = testCase.law
    }
}
