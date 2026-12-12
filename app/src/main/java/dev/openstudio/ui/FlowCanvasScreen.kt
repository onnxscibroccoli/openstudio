package dev.openstudio.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import dev.openstudio.flow.FlowGraph
import dev.openstudio.flow.StudioRepository
import dev.openstudio.flow.outputPorts

private const val NodeW = 220f
private const val NodeH = 88f

@Composable
fun FlowCanvasScreen() {
    var graph by remember { mutableStateOf(StudioRepository.graph()) }
    var selected by remember { mutableStateOf(graph.nodes.firstOrNull()?.id) }
    var panX by remember { mutableFloatStateOf(0f) }
    var panY by remember { mutableFloatStateOf(0f) }
    var scale by remember { mutableFloatStateOf(1f) }
    val scheme = MaterialTheme.colorScheme
    Column(Modifier.fillMaxSize()) {
        Canvas(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .background(scheme.background)
                .pointerInput(Unit) {
                    detectTransformGestures { _, pan, zoom, _ ->
                        panX += pan.x
                        panY += pan.y
                        scale = (scale * zoom).coerceIn(0.55f, 1.6f)
                    }
                },
        ) {
            graph.edges.forEach { edge ->
                val from = graph.nodes.find { it.id == edge.from } ?: return@forEach
                val to = graph.nodes.find { it.id == edge.to } ?: return@forEach
                val start = Offset(panX + (from.x + NodeW / 2f) * scale, panY + (from.y + NodeH) * scale)
                val end = Offset(panX + (to.x + NodeW / 2f) * scale, panY + to.y * scale)
                val path = Path().apply {
                    moveTo(start.x, start.y)
                    cubicTo(start.x, start.y + 48f, end.x, end.y - 48f, end.x, end.y)
                }
                drawPath(path, scheme.primary, style = Stroke(width = 3f))
            }
            graph.nodes.forEach { node ->
                val left = panX + node.x * scale
                val top = panY + node.y * scale
                drawRoundRect(
                    color = if (node.id == selected) scheme.primary else scheme.surface,
                    topLeft = Offset(left, top),
                    size = androidx.compose.ui.geometry.Size(NodeW * scale, NodeH * scale),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(18f, 18f),
                )
            }
        }
        val node = graph.nodes.find { it.id == selected }
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("Drag a block, then wire its ports. Calls stay on this phone.", style = MaterialTheme.typography.bodyMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                graph.nodes.take(6).forEach { item ->
                    Button(onClick = { selected = item.id }) { Text(item.title.take(8)) }
                }
            }
            if (node != null) {
                Text(node.title, style = MaterialTheme.typography.titleMedium)
                Text(
                    node.kind.name,
                    modifier = Modifier.pointerInput(node.id) {
                        detectDragGestures { change, drag ->
                            change.consume()
                            graph = graph.move(node.id, drag.x / scale, drag.y / scale)
                            StudioRepository.saveGraph(graph)
                        }
                    },
                )
                outputPorts(node.kind).forEach { port ->
                    val current = graph.edges.find { it.from == node.id && it.fromPort == port }?.to.orEmpty()
                    OutlinedTextField(
                        value = current,
                        onValueChange = { target ->
                            graph = graph.rewire(node.id, port, target)
                            StudioRepository.saveGraph(graph)
                        },
                        label = { Text("$port goes to node id") },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}

private fun FlowGraph.move(id: String, dx: Float, dy: Float): FlowGraph {
    return copy(nodes = nodes.map { if (it.id == id) it.copy(x = it.x + dx, y = it.y + dy) else it })
}

private fun FlowGraph.rewire(from: String, port: String, target: String): FlowGraph {
    val kept = edges.filterNot { it.from == from && it.fromPort == port }
    if (target.isBlank() || nodes.none { it.id == target }) return copy(edges = kept)
    return copy(edges = kept + dev.openstudio.flow.FlowEdge("e-${from}-$port", from, port, target))
}
