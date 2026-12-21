// Expand a burst of contextual child ideas from the selected node into the SHARED
// council Branchburst op log (Ctrl+Alt+Shift+G), rendered as map children. The
// ideas land in the same durable log the swarm and web console share. Opt-in:
// with no brainstorm seam URL configured the standard add-on is unchanged.
import org.freeplane.core.util.LogUtils
import com.barrymac.freeplane.addons.llm.neuros.NeurosBrainstormAction

LogUtils.info('NeurosBrainstorm menu item invoked.')
NeurosBrainstormAction.run(c, ui)
