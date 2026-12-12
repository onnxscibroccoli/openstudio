package dev.openstudio.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import dev.openstudio.flow.FlowEdge
import dev.openstudio.flow.FlowGraph
import dev.openstudio.flow.FlowNode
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
    val latestGraph by rememberUpdatedState(graph)
    val scheme = MaterialTheme.colorScheme
    val paint = remember { android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG) }
    fun select(node: FlowNode) { selected = node.id }
    fun save(updated: FlowGraph) { graph = updated; StudioRepository.saveGraph(updated) }
    Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Call flow", style = MaterialTheme.typography.headlineSmall)
        Text("Tap a block or select its name below. Pan or pinch to explore.")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { scale = (scale / 1.25f).coerceAtLeast(0.55f) }) { Text("Zoom out") }
            OutlinedButton(onClick = { scale = (scale * 1.25f).coerceAtMost(2.5f) }) { Text("Zoom in") }
            OutlinedButton(onClick = { panX = 0f; panY = 0f; scale = 1f }) { Text("Reset") }
        }
        Canvas(
            Modifier.weight(1f).fillMaxWidth().background(scheme.background)
                .pointerInput(Unit) {
                    detectTapGestures { tap ->
                        latestGraph.nodes.lastOrNull { n ->
                            val x = (tap.x - panX) / scale
                            val y = (tap.y - panY) / scale
                            x in n.x..(n.x + NodeW) && y in n.y..(n.y + NodeH)
                        }?.let { selected = it.id }
                    }
                }
                .pointerInput(Unit) {
                    detectTransformGestures { _, pan, zoom, _ ->
                        panX += pan.x
                        panY += pan.y
                        scale = (scale * zoom).coerceIn(0.55f, 2.5f)
                    }
                },
        ) {
            graph.edges.forEach { edge ->
                val from = graph.nodes.find { it.id == edge.from } ?: return@forEach
                val to = graph.nodes.find { it.id == edge.to } ?: return@forEach
                val start = Offset(panX + (from.x + NodeW / 2) * scale, panY + (from.y + NodeH) * scale)
                val end = Offset(panX + (to.x + NodeW / 2) * scale, panY + to.y * scale)
                val path = Path().apply {
                    moveTo(start.x, start.y)
                    cubicTo(start.x, start.y + 48f * scale, end.x, end.y - 48f * scale, end.x, end.y)
                }
                drawPath(path, scheme.primary, style = Stroke(width = 2.5f))
            }
            graph.nodes.forEach { node ->
                val left = panX + node.x * scale
                val top = panY + node.y * scale
                val active = node.id == selected
                val size = Size(NodeW * scale, NodeH * scale)
                val radius = CornerRadius(12f * scale)
                drawRoundRect(if (active) scheme.primary else scheme.surfaceVariant, Offset(left, top), size, radius)
                drawRoundRect(scheme.outline, Offset(left, top), size, radius, style = Stroke(1.5f))
                paint.color = (if (active) scheme.onPrimary else scheme.onSurfaceVariant).toArgb()
                paint.textAlign = android.graphics.Paint.Align.CENTER
                paint.textSize = 22f * scale
                val title = node.title
                val measured = paint.measureText(title)
                if (measured > (NodeW - 16f) * scale) paint.textSize *= (NodeW - 16f) * scale / measured
                drawContext.canvas.nativeCanvas.drawText(title, left + size.width / 2, top + size.height / 2 - (paint.ascent() + paint.descent()) / 2, paint)
            }
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            graph.nodes.forEach { item ->
                OutlinedButton(onClick = { select(item) }) {
                    Text(if (selected == item.id) "${item.title} (selected)" else item.title)
                }
            }
        }
        val node = graph.nodes.find { it.id == selected }
        if (node != null) {
            Column(Modifier.fillMaxWidth().height(230.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(node.title, style = MaterialTheme.typography.titleMedium)
                Text(node.kind.name)
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    listOf("Left" to (-40f to 0f), "Right" to (40f to 0f), "Up" to (0f to -40f), "Down" to (0f to 40f)).forEach { (label, delta) ->
                        OutlinedButton(onClick = {
                            save(graph.copy(nodes = graph.nodes.map { if (it.id == node.id) it.copy(x = it.x + delta.first, y = it.y + delta.second) else it }))
                        }) { Text(label) }
                    }
                }
                outputPorts(node.kind).forEach { port ->
                    val current = graph.edges.find { it.from == node.id && it.fromPort == port }?.to
                    var expanded by remember(node.id, port) { mutableStateOf(false) }
                    Box {
                        Button(onClick = { expanded = true }, modifier = Modifier.fillMaxWidth()) {
                            Text("$port → ${graph.nodes.find { it.id == current }?.title ?: "Not connected"}")
                        }
                        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                            DropdownMenuItem(text = { Text("Disconnect") }, onClick = {
                                save(graph.copy(edges = graph.edges.filterNot { it.from == node.id && it.fromPort == port }))
                                expanded = false
                            })
                            graph.nodes.filter { it.id != node.id }.forEach { target ->
                                DropdownMenuItem(text = { Text(target.title) }, onClick = {
                                    val kept = graph.edges.filterNot { it.from == node.id && it.fromPort == port }
                                    save(graph.copy(edges = kept + FlowEdge("e-${node.id}-$port", node.id, port, target.id)))
                                    expanded = false
                                })
                            }
                        }
                    }
                }
            }
        }
    }
}
