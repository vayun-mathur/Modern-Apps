package com.vayunmathur.games.logicgate.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.games.logicgate.R
import com.vayunmathur.games.logicgate.domain.levels.Chapter
import com.vayunmathur.games.logicgate.domain.levels.ChipGroups
import com.vayunmathur.games.logicgate.domain.levels.LevelDef
import com.vayunmathur.games.logicgate.domain.levels.LevelRegistry
import com.vayunmathur.games.logicgate.domain.levels.TrayGroup
import com.vayunmathur.games.logicgate.domain.model.Board
import com.vayunmathur.games.logicgate.domain.model.ChipCatalog
import com.vayunmathur.games.logicgate.domain.model.ChipInfo
import com.vayunmathur.games.logicgate.domain.model.Chips
import com.vayunmathur.games.logicgate.domain.model.Circuit
import com.vayunmathur.games.logicgate.domain.model.CustomChip
import com.vayunmathur.games.logicgate.domain.model.LevelInput
import com.vayunmathur.games.logicgate.domain.model.LevelIo
import com.vayunmathur.games.logicgate.domain.model.LevelOutput
import com.vayunmathur.games.logicgate.domain.model.NodeId
import com.vayunmathur.games.logicgate.domain.model.Pin
import com.vayunmathur.games.logicgate.domain.model.PinChips
import com.vayunmathur.games.logicgate.domain.model.PinRef
import com.vayunmathur.games.logicgate.domain.model.PinSide
import com.vayunmathur.games.logicgate.domain.model.Wire
import com.vayunmathur.games.logicgate.domain.sim.CaseResult
import com.vayunmathur.games.logicgate.domain.sim.Scoring
import com.vayunmathur.games.logicgate.domain.sim.Verifier
import com.vayunmathur.games.logicgate.domain.sim.VerifyProblem
import com.vayunmathur.games.logicgate.domain.sim.VerifyResult
import com.vayunmathur.games.logicgate.platform.ComponentCard
import com.vayunmathur.games.logicgate.platform.EditorMode
import com.vayunmathur.games.logicgate.platform.GameUiState
import com.vayunmathur.games.logicgate.platform.LevelCard
import com.vayunmathur.games.logicgate.platform.LogicActions
import com.vayunmathur.games.logicgate.platform.ProgressionUiState
import com.vayunmathur.games.logicgate.platform.SandboxUiState
import com.vayunmathur.games.logicgate.platform.Selection
import com.vayunmathur.games.logicgate.ui.canvas.TrashZone
import com.vayunmathur.library.ui.ConfirmDialog
import com.vayunmathur.library.ui.IconLightbulb
import com.vayunmathur.library.ui.IconMemory
import com.vayunmathur.library.ui.IconScience
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Spacing
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.util.BottomNavBar
import com.vayunmathur.library.util.BottomNavBarItem

private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"

/**
 * Non-store screenshots (`group = "translate"`) providing red-box visual context in
 * `metadata_data/photos/games-logicgate/strings.json` for every translatable string.
 */
class TranslatePreviews {
    private fun progressionCards(
        levels: List<LevelDef>,
        range: IntRange,
    ): List<LevelCard> =
        levels
            .mapIndexed { i, l ->
                LevelCard(
                    id = l.id,
                    number = i + 1,
                    title = l.title,
                    chapter = l.chapter,
                    unlocked = true,
                    stars = if (i % 2 == 0) 3 else 0,
                    bestCost = if (i % 2 == 0) l.par else null,
                    par = l.par,
                )
            }.slice(range)

    private fun sandboxBoardWithPins(): Board {
        val io = LevelIo(inputs = listOf(Pin("a", 1)), outputs = listOf(Pin("o", 1)))
        var c = Circuit.forLevel(io)
        val inputNode = c.nodes.first { it is LevelInput }.id
        val outputNode = c.nodes.first { it is LevelOutput }.id
        val lookup = Chips.lookup(io)
        c = requireNotNull(c.connect(PinRef(inputNode, PinSide.OUT, 0), PinRef(outputNode, PinSide.IN, 0), lookup))
        return Board(c, io)
    }

    private fun sandboxEditorState(
        board: Board,
        selectedWire: Wire? = null,
    ): GameUiState {
        val chips = PinChips.all + listOfNotNull(Chips[Chips.NAND], Chips[Chips.NOT])
        val catalog = ChipCatalog.Builtin
        return GameUiState(
            mode = EditorMode.Sandbox("custom:1", "Component 1", "My components"),
            board = board,
            catalog = catalog,
            chips = chips,
            manualInputs = List(board.io.inputs.size) { 0 },
            tray = ChipGroups.sections(chips, catalog),
            defaultGroup = TrayGroup.Pins,
            selection = selectedWire?.let { Selection.OfWire(it) },
            live = Verifier.manual(board.io, board.circuit, List(board.io.inputs.size) { 0 }),
            cost = 0,
            fitToken = 1,
        )
    }

    @Composable
    private fun BriefCatalogPage(levels: List<Pair<Int, LevelDef>>) {
        LogicGateTheme {
            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                Column(
                    Modifier
                        .fillMaxSize()
                        .padding(horizontal = Spacing.md, vertical = Spacing.xl),
                    verticalArrangement = Arrangement.spacedBy(Spacing.sm),
                ) {
                    for ((number, level) in levels) {
                        Surface(
                            color = MaterialTheme.colorScheme.surface,
                            shape = MaterialTheme.shapes.medium,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                Modifier.padding(Spacing.sm),
                                verticalArrangement = Arrangement.spacedBy(Spacing.xs),
                            ) {
                                Text(
                                    stringResource(R.string.lg_level_title, number, stringResource(level.title)),
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                                Text(
                                    stringResource(level.brief),
                                    style = MaterialTheme.typography.bodySmall,
                                )
                                Surface(
                                    color = MaterialTheme.colorScheme.secondaryContainer,
                                    shape = MaterialTheme.shapes.small,
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Row(
                                        Modifier.padding(Spacing.xs),
                                        horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        IconLightbulb(tint = MaterialTheme.colorScheme.tertiary)
                                        Text(
                                            stringResource(level.hint),
                                            style = MaterialTheme.typography.bodySmall,
                                            modifier = Modifier.weight(1f),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun ChipCatalogPage(chipIds: List<String>) {
        LogicGateTheme {
            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                Column(
                    Modifier
                        .fillMaxSize()
                        .padding(horizontal = Spacing.md, vertical = Spacing.xl),
                    verticalArrangement = Arrangement.spacedBy(Spacing.xs),
                ) {
                    for (id in chipIds) {
                        val blurb = ChipInfo.blurb(id) ?: continue
                        Surface(
                            color = MaterialTheme.colorScheme.surface,
                            shape = MaterialTheme.shapes.medium,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                Modifier.padding(horizontal = Spacing.md, vertical = Spacing.xs),
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                Text(
                                    chipLabel(id),
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                                Text(
                                    stringResource(blurb),
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "90-progression-routing-arith", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview90ProgressionRoutingArith() {
        LogicGateTheme {
            ProgressionScreen(
                ProgressionUiState(progressionCards(LevelRegistry.levels, 9..15)),
                onOpenLevel = {},
                onOpenGameCenter = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "91-progression-arith-mem", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview91ProgressionArithMem() {
        LogicGateTheme {
            ProgressionScreen(
                ProgressionUiState(progressionCards(LevelRegistry.levels, 16..22)),
                onOpenLevel = {},
                onOpenGameCenter = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "92-progression-mem-cpu", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview92ProgressionMemCpu() {
        LogicGateTheme {
            ProgressionScreen(
                ProgressionUiState(progressionCards(LevelRegistry.levels, 23..27)),
                onOpenLevel = {},
                onOpenGameCenter = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "93-sandbox-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview93SandboxEmpty() {
        LogicGateTheme {
            SandboxScreen(
                SandboxUiState(),
                onOpen = {},
                onCreate = {},
                onOpenGameCenter = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "94-sandbox-list", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview94SandboxList() {
        LogicGateTheme {
            val defaultGroup = stringResource(R.string.lg_component_default_group)
            val defaultName = stringResource(R.string.lg_component_default_name, 1)
            SandboxScreen(
                SandboxUiState(
                    listOf(
                        ComponentCard("custom:1", defaultName, defaultGroup, inputs = 2, outputs = 1, cost = 5),
                        ComponentCard("custom:2", "Loop Gate", defaultGroup, inputs = 2, outputs = 2, cost = null),
                    ),
                ),
                onOpen = {},
                onCreate = {},
                onOpenGameCenter = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "95-bottom-nav", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview95BottomNav() {
        LogicGateTheme {
            val cards =
                listOf(
                    LevelCard("not", 1, R.string.lg_chip_not_label, Chapter.BASICS, true, 3, 1, 1),
                    LevelCard("and", 2, R.string.lg_chip_and_label, Chapter.BASICS, true, 2, 2, 2),
                )
            Column(Modifier.fillMaxSize()) {
                Box(Modifier.weight(1f)) {
                    ProgressionScreen(
                        ProgressionUiState(cards),
                        onOpenLevel = {},
                        onOpenGameCenter = {},
                    )
                }
                BottomNavBar {
                    BottomNavBarItem(
                        selected = true,
                        onClick = {},
                        icon = { IconMemory() },
                        label = stringResource(R.string.lg_tab_computer),
                    )
                    BottomNavBarItem(
                        selected = false,
                        onClick = {},
                        icon = { IconScience() },
                        label = stringResource(R.string.lg_tab_sandbox),
                    )
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "96-sandbox-editor", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview96SandboxEditor() {
        val board = sandboxBoardWithPins()
        val wire = board.circuit.wires.first()
        LogicGateTheme {
            GameScreen(
                state = sandboxEditorState(board, selectedWire = wire),
                actions = LogicActions.Noop,
                onBack = {},
                onNext = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "97-component-sheet-pins", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview97ComponentSheetPins() {
        val io = LevelIo(inputs = listOf(Pin("a", 1)), outputs = emptyList())
        val board = Board(Circuit.forLevel(io), io)
        LogicGateTheme {
            ComponentSheet(
                state = sandboxEditorState(board),
                actions = LogicActions.Noop,
                onDelete = {},
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "98-component-sheet-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview98ComponentSheetEmpty() {
        LogicGateTheme {
            ComponentSheet(
                state = sandboxEditorState(Board.Empty),
                actions = LogicActions.Noop,
                onDelete = {},
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "99-component-delete-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99ComponentDeleteDialog() {
        LogicGateTheme {
            ConfirmDialog(
                title = stringResource(R.string.lg_component_delete_title, "Adder"),
                message = stringResource(R.string.lg_component_delete_message),
                confirmLabel = stringResource(R.string.lg_delete),
                destructive = true,
                onConfirm = {},
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "100-test-panel-expanded", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview100TestPanelExpanded() {
        val bit = requireNotNull(LevelRegistry["bit"])
        val circuit = Circuit.forLevel(bit.io)
        val cases =
            listOf(
                CaseResult("load=1, d=1 → q=1", listOf(1, 1), listOf(1), listOf(1), ok = true),
                CaseResult("load=0, hold q=1", listOf(0, 0), listOf(1), listOf(0), ok = false),
                CaseResult("load=1, d=0 → q=0", listOf(0, 1), listOf(0), listOf(0), ok = true),
            )
        val verify =
            VerifyResult(
                cases = cases,
                oscillating = setOf(NodeId(1)),
                problem = VerifyProblem.NO_RAM,
            )
        val state =
            GameUiState(
                mode = EditorMode.Level(bit),
                board = Board(circuit, bit.io),
                catalog = ChipCatalog.Builtin,
                chips = emptyList(),
                manualInputs = listOf(0, 0),
                verify = verify,
                probeCase = 1,
                cost = 5,
            )
        LogicGateTheme {
            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                Column(Modifier.padding(top = Spacing.xl)) {
                    TestPanel(state = state, actions = LogicActions.Noop, initialExpanded = true)
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "101-test-panel-states", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview101TestPanelStates() {
        val not = requireNotNull(LevelRegistry["not"])
        val circuit = Circuit.forLevel(not.io)
        val cases =
            listOf(
                CaseResult("NOT 0 = 1", listOf(0), listOf(1), listOf(1), ok = true),
                CaseResult("NOT 1 = 0", listOf(1), listOf(0), listOf(0), ok = true),
            )
        val liveState =
            GameUiState(
                mode = EditorMode.Level(not),
                board = Board(circuit, not.io),
                catalog = ChipCatalog.Builtin,
                chips = emptyList(),
                manualInputs = listOf(0),
                verify = VerifyResult(cases),
                probeCase = null,
                cost = 1,
            )
        val checkingState = liveState.copy(verify = null)
        val armedTrash = TrashZone().apply { armed = true }
        val hotTrash =
            TrashZone().apply {
                armed = true
                hovering = true
            }
        LogicGateTheme {
            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                Column(
                    Modifier
                        .fillMaxSize()
                        .padding(horizontal = Spacing.md, vertical = Spacing.xl),
                    verticalArrangement = Arrangement.spacedBy(Spacing.md),
                ) {
                    TestPanel(state = liveState, actions = LogicActions.Noop, initialExpanded = true)
                    TestPanel(state = checkingState, actions = LogicActions.Noop, initialExpanded = false)
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(64.dp)
                            .background(MaterialTheme.colorScheme.surface),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(stringResource(R.string.lg_loading))
                    }
                    Box(Modifier.fillMaxWidth().height(56.dp)) {
                        TrashOverlay(armedTrash, Modifier.matchParentSize())
                    }
                    Box(Modifier.fillMaxWidth().height(56.dp)) {
                        TrashOverlay(hotTrash, Modifier.matchParentSize())
                    }
                    Surface(
                        shape = MaterialTheme.shapes.small,
                        color = MaterialTheme.colorScheme.inverseSurface,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            stringResource(R.string.lg_wire_same_side),
                            color = MaterialTheme.colorScheme.inverseOnSurface,
                            modifier = Modifier.padding(Spacing.md),
                        )
                    }
                    Surface(
                        shape = MaterialTheme.shapes.small,
                        color = MaterialTheme.colorScheme.inverseSurface,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            stringResource(R.string.lg_wire_width, 8, 1, stringResource(R.string.lg_chip_split8_label)),
                            color = MaterialTheme.colorScheme.inverseOnSurface,
                            modifier = Modifier.padding(Spacing.md),
                        )
                    }
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "102-bus-value-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview102BusValueDialog() {
        LogicGateTheme {
            BusValueDialog(
                pin = Pin("a", 8),
                value = 0x3F,
                onValue = {},
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "103-computer-complete", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview103ComputerComplete() {
        val computer = requireNotNull(LevelRegistry["computer"])
        val circuit = Circuit.forLevel(computer.io)
        val state =
            GameUiState(
                mode = EditorMode.Level(computer),
                board = Board(circuit, computer.io),
                catalog = ChipCatalog.Builtin,
                chips = emptyList(),
                manualInputs = emptyList(),
                won = true,
                stars = Scoring.stars(true, computer.par, computer.par),
                cost = computer.par,
                nextLevelId = null,
            )
        LogicGateTheme {
            LevelCompleteOverlay(
                state = state,
                level = computer,
                onNext = null,
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "104-brief-sheet", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview104BriefSheet() {
        val busMux = requireNotNull(LevelRegistry["bus_mux"])
        LogicGateTheme {
            BriefSheet(level = busMux, number = 11, onDismiss = {}, initialHintShown = false)
        }
    }

    @PreviewTest
    @Preview(name = "105-brief-sheet-computer", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview105BriefSheetComputer() {
        val computer = requireNotNull(LevelRegistry["computer"])
        LogicGateTheme {
            BriefSheet(level = computer, number = 28, onDismiss = {}, initialHintShown = true)
        }
    }

    @PreviewTest
    @Preview(name = "106-chip-info-builtin", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview106ChipInfoBuiltin() {
        val nand = requireNotNull(Chips[Chips.NAND])
        LogicGateTheme {
            ChipInfoSheet(chip = nand, group = null, onAdd = {}, onDismiss = {})
        }
    }

    @PreviewTest
    @Preview(name = "107-chip-info-custom", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview107ChipInfoCustom() {
        val io = LevelIo(inputs = listOf(Pin("a", 1), Pin("b", 1)), outputs = listOf(Pin("s", 1)))
        val custom = CustomChip("custom:1", "Half Adder", "Adders", Board(Circuit.forLevel(io), io))
        LogicGateTheme {
            ChipInfoSheet(chip = custom.toSpec(nandCost = 5), group = custom.group, onAdd = {}, onDismiss = {})
        }
    }

    @PreviewTest
    @Preview(name = "108-briefs-1", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview108Briefs1() {
        BriefCatalogPage(LevelRegistry.levels.mapIndexed { i, l -> (i + 1) to l }.slice(0..4))
    }

    @PreviewTest
    @Preview(name = "109-briefs-2", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview109Briefs2() {
        BriefCatalogPage(LevelRegistry.levels.mapIndexed { i, l -> (i + 1) to l }.slice(5..9))
    }

    @PreviewTest
    @Preview(name = "110-briefs-3", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview110Briefs3() {
        BriefCatalogPage(LevelRegistry.levels.mapIndexed { i, l -> (i + 1) to l }.slice(10..14))
    }

    @PreviewTest
    @Preview(name = "111-briefs-4", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview111Briefs4() {
        BriefCatalogPage(LevelRegistry.levels.mapIndexed { i, l -> (i + 1) to l }.slice(15..19))
    }

    @PreviewTest
    @Preview(name = "112-briefs-5", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview112Briefs5() {
        BriefCatalogPage(LevelRegistry.levels.mapIndexed { i, l -> (i + 1) to l }.slice(20..24))
    }

    @PreviewTest
    @Preview(name = "113-briefs-6", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview113Briefs6() {
        BriefCatalogPage(LevelRegistry.levels.mapIndexed { i, l -> (i + 1) to l }.slice(25..27))
    }

    @PreviewTest
    @Preview(name = "114-chips-1", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview114Chips1() {
        val ids = Chips.all.map { it.id }.slice(0..7).filter { ChipInfo.blurb(it) != null }
        ChipCatalogPage(ids)
    }

    @PreviewTest
    @Preview(name = "115-chips-2", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview115Chips2() {
        val ids = Chips.all.map { it.id }.slice(8..15).filter { ChipInfo.blurb(it) != null }
        ChipCatalogPage(ids)
    }

    @PreviewTest
    @Preview(name = "116-chips-3", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview116Chips3() {
        val ids = Chips.all.map { it.id }.slice(16..23).filter { ChipInfo.blurb(it) != null }
        ChipCatalogPage(ids)
    }

    @PreviewTest
    @Preview(name = "117-chips-4", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview117Chips4() {
        val ids = Chips.all.map { it.id }.slice(24..31).filter { ChipInfo.blurb(it) != null }
        ChipCatalogPage(ids)
    }

    @PreviewTest
    @Preview(name = "118-chips-5", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview118Chips5() {
        val ids = Chips.all.map { it.id }.slice(32..39).filter { ChipInfo.blurb(it) != null }
        ChipCatalogPage(ids)
    }

    @PreviewTest
    @Preview(name = "119-chips-6", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview119Chips6() {
        val ids =
            (Chips.all.map { it.id }.slice(40..41) + listOf(PinChips.all.first().id, PinChips.all.last().id))
                .filter { ChipInfo.blurb(it) != null }
        ChipCatalogPage(ids)
    }
}
