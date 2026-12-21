package com.barrymac.freeplane.addons.llm.neuros

import org.freeplane.core.util.LogUtils
import com.barrymac.freeplane.addons.llm.ConfigKeys
import com.barrymac.freeplane.addons.llm.ui.UiHelper

/**
 * Map-native Branchburst brainstorming: a Ctrl+Alt+Shift+G expand burst on the
 * selected node commits 3-4 contextual child ideas to the SHARED council op log
 * and renders them as map children. The ideas land in the same durable log the
 * swarm and web console share, so a burst begun in Freeplane is visible everywhere.
 *
 * Fail-honest and opt-in: with no brainstorm URL configured the standard add-on
 * is unchanged; a refused/offline burst is reported, never thrown into the UI.
 */
class NeurosBrainstormAction {

    static void run(def c, def ui) {
        LogUtils.info('NeurosBrainstorm action started.')
        try {
            def node = c.selected
            if (node == null) {
                UiHelper.showInformationMessage(ui, 'Select a node to expand ideas from first.')
                return
            }
            String seamUrl = ConfigKeys.read(BrainstormClient.URL_KEY, '')
            if (!seamUrl?.trim()) {
                UiHelper.showInformationMessage(ui,
                        'Brainstorming is not connected yet. Set the brainstorm seam URL in the ' +
                                'Chat GPT Communicator settings, neurOS section, to share ideas with the council.')
                return
            }
            KnowledgeContext context = KnowledgeContext.discover(node.map.file)
            if (!context.isEnabled()) {
                UiHelper.showInformationMessage(ui, context.reason)
                return
            }
            Map result = BrainstormClient.expandBurst(seamUrl, [
                    scope      : context.source.scope,
                    parentId   : node.id,
                    parentTitle: node.text ?: node.id,
                    count      : 3,
                    actor      : 'freeplane-operator',
                    actorClass : 'HUMAN',
            ])
            if (!result.ok) {
                String why = result.rateLimited ? 'the share rate budget is busy — try again shortly' :
                        (result.error ?: 'the seam refused the burst')
                UiHelper.showInformationMessage(ui, "Ideas not shared: ${why}. Your map is unchanged.")
                return
            }
            int added = renderChildren(node, result)
            UiHelper.showInformationMessage(ui,
                    "Shared ${added} idea(s) to the council brainstorm log" +
                            (result.idempotentReplay ? ' (replayed an identical burst)' : '') + '.')
        } catch (Exception problem) {
            LogUtils.severe("Error in NeurosBrainstorm action: ${problem.message}", problem)
            UiHelper.showErrorMessage(ui, "Brainstorm Error: ${problem.message}")
        }
    }

    /** Render the burst's new child ideas as map children (human-first titles). */
    private static int renderChildren(def node, Map result) {
        List nodes = (result.nodes ?: []) as List
        int added = 0
        nodes.findAll { it.parentId == node.id && it.title }.each { idea ->
            node.createChild(idea.title as String)
            added++
        }
        return added
    }
}
