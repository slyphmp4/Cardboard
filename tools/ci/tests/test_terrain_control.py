"""Replay the JFR failure signature without starting Minecraft."""
from io import StringIO
from pathlib import Path
import sys
import tempfile
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import terrain_control as control

EVENT = """jdk.JavaExceptionThrow {
  message = "Recursive update"
  thrownClass = java.lang.IllegalStateException (classLoader = bootstrap)
  eventThread = "Worker-Main-2" (javaThreadId = 51)
  stackTrace = [
    java.util.concurrent.ConcurrentHashMap.computeIfAbsent(Object, Function) line: 1779
    net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplateManager.get(Identifier) line: 85
    net.minecraft.world.level.chunk.ChunkGenerator.createStructuresForSets(List) line: 517
    java.util.concurrent.CompletableFuture$AsyncSupply.run() line: 1789
    java.util.concurrent.ForkJoinPool.helpAsyncBlocker(Executor, ForkJoinPool$ManagedBlocker) line: 2674
    java.util.concurrent.CompletableFuture.join() line: 2138
    com.mojang.datafixers.types.Type.rewrite(TypeRewriteRule, PointFreeRule) line: 196
    net.minecraft.util.datafix.DataFixTypes.updateToCurrentVersion(DataFixer, CompoundTag, int) line: 99
    net.minecraft.world.level.levelgen.structure.templatesystem.loader.TemplateSource.readStructure(CompoundTag) line: 75
    net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplateManager.tryLoad(Identifier) line: 95
    java.util.concurrent.ConcurrentHashMap.computeIfAbsent(Object, Function) line: 1724
    net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplateManager.get(Identifier) line: 85
  ]
}
"""
ERROR = """[08:54:12] [Worker-Main-1/ERROR]: Caught exception in thread Thread[#50,Worker-Main-1,5,main]
net.minecraft.ReportedException: Exception generating new chunk
Caused by: java.lang.IllegalStateException: Requested chunk unavailable during world generation
    at knot//net.minecraft.server.level.WorldGenRegion.getChunk(WorldGenRegion.java:149)
    at knot//net.minecraft.world.level.chunk.ChunkGenerator.createReferences(ChunkGenerator.java:552)
    at knot//net.minecraft.world.level.chunk.status.ChunkStatusTasks.generateStructureReferences(ChunkStatusTasks.java:70)
"""


class TerrainControlTest(unittest.TestCase):
    def test_requires_matching_frames_in_a_single_event(self):
        self.assertTrue(control.record_worker_errors(StringIO(EVENT), StringIO()))
        start, end = EVENT.split('    java.util.concurrent.CompletableFuture.join')
        for raw in ('', EVENT.replace('Worker-Main-2', 'Server thread'),
                    EVENT.replace('Type.rewrite', 'Type.read'),
                    EVENT.replace('Recursive update', 'another cause'),
                    EVENT.replace('IllegalStateException', 'IllegalArgumentException'),
                    start + '  ]\n}\n' + 'jdk.JavaExceptionThrow {\n' + end,
                    EVENT.replace('TemplateSource.readStructure', 'TemplateSource.readOther'),
                    EVENT.replace('StructureTemplateManager.get', 'OtherCache.get', 1),
                    EVENT[:EVENT.rfind('    net.minecraft.')] + '  ]\n}\n'):
            with self.subTest(raw=raw):
                self.assertFalse(control.record_worker_errors(StringIO(raw), StringIO()))

    def test_another_worker_failure_after_diagnostic_limit_still_blocks(self):
        extra = EVENT.replace('java.lang.IllegalStateException', 'java.util.concurrent.CompletionException').replace('Recursive update', 'bad chunk')
        self.assertFalse(control.record_worker_errors(StringIO(EVENT * 31 + extra), StringIO()))
        self.assertFalse(control.record_worker_errors(
            StringIO(EVENT + EVENT.replace('Recursive update', 'unrelated error')), StringIO()))

    def classify(self, game='26.4', profile='fabric', *, recorded=True, error=ERROR, failure=None, extra=''):
        api = '0.169.4+26.4' if game == '26.4' else '0.170.1+26.4.1'
        version = '26.4.3' if game == '26.4' else '26.4.4-dev.1'
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp)
            (path / 'console-generation.log').write_text(
                f'Loading Minecraft {game} with Fabric Loader 0.20.1\n- minecraft {game}\n- fabric-api {api}\n'
                '- terralith 3.0.0+26.4\n- lithostitched 2.0.9\n'
                + (f'- cardboard {version}\n' if profile == 'cardboard' else '') + error + extra)
            return control.known_control_failure(path, game, profile, {'terralith', 'lithostitched'},
                                                 failure or control.harness.ChunkGenerationFailure(), recorded)

    def test_candidate_never_qualifies_and_only_pinned_controls_are_eligible(self):
        self.assertFalse(self.classify('26.4.1', 'cardboard'))
        self.assertFalse(self.classify('26.4.2'))
        self.assertTrue(self.classify('26.4.1'))
        self.assertTrue(self.classify('26.4'))
        self.assertTrue(self.classify('26.4', 'cardboard'))
        self.assertFalse(self.classify(extra='- cardboard 26.4.4-dev.1\n'))
        self.assertFalse(self.classify(extra='- c2me test\n'))
        self.assertFalse(self.classify(extra='- lithostitched other\n'))

    def test_missing_proof_different_failure_or_extra_error_blocks(self):
        self.assertFalse(self.classify(recorded=False))
        self.assertFalse(self.classify(failure=TimeoutError()))
        self.assertFalse(self.classify(failure=RuntimeError('unexpected exit')))
        self.assertFalse(self.classify(error=ERROR.replace('createReferences', 'createBiomes')))
        self.assertFalse(self.classify(extra='[Server thread/ERROR]: unrelated failure\n'))
        self.assertFalse(self.classify(extra='Caused by: java.lang.IllegalStateException: unrelated\n'))
