"""Replay the JFR failure signature without starting Minecraft."""
from io import StringIO
from pathlib import Path
import sys
import tempfile
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import terrain_control as control

# Three recorded exceptions from the Fabric 26.4 reference in run 52266116136.
EVENT = Path(__file__).with_name('terralith-control.jfr.txt').read_text()
ROOT, WRAPPER, CHUNK = EVENT.split('\n\n')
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
        start, end = EVENT.split('    java.util.concurrent.CompletableFuture.join', 1)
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

    def test_only_complete_reference_stacks_are_accepted(self):
        for before, after in (
            ('line: 196', 'line: 197'),
            ('    java.lang.Exception.<init>', '    other.Task.run() line: 42\n    java.lang.Exception.<init>'),
            ('    java.util.concurrent.ForkJoinWorkerThread.run() line: 187', '    ...'),
            ('TypeRewriteRule, PointFreeRule', 'OtherRule, PointFreeRule'),
            ('CompletableFuture.encodeThrowable', 'CompletableFuture.otherMethod'),
            ('WorldGenRegion.getChunk', 'OtherRegion.getChunk'),
        ):
            with self.subTest(before=before):
                altered = EVENT.replace(before, after, 1)
                self.assertNotEqual(altered, EVENT)
                self.assertFalse(control.record_worker_errors(StringIO(altered), StringIO()))

    def test_requires_matching_worker_and_subsequent_chunk_failure(self):
        other_worker = EVENT.replace('Worker-Main-2', 'Worker-Main-4').replace('javaThreadId = 51', 'javaThreadId = 70')
        self.assertTrue(control.record_worker_errors(StringIO(other_worker), StringIO()))
        for raw in (ROOT, ROOT + '\n' + CHUNK, ROOT + '\n' + WRAPPER,
                    ROOT + '\n' + WRAPPER.replace('Worker-Main-2', 'Worker-Main-4') + '\n' + CHUNK,
                    ROOT + '\n' + WRAPPER.replace('javaThreadId = 51', 'javaThreadId = 70') + '\n' + CHUNK,
                    CHUNK + ROOT + '\n' + WRAPPER, EVENT + ROOT[:-5]):
            with self.subTest(size=len(raw)):
                self.assertFalse(control.record_worker_errors(StringIO(raw), StringIO()))

    def test_another_worker_failure_after_diagnostic_limit_still_blocks(self):
        extra = EVENT.replace('java.lang.IllegalStateException', 'java.util.concurrent.CompletionException').replace('Recursive update', 'bad chunk')
        many = (ROOT + '\n' + WRAPPER + '\n') * 31 + CHUNK
        self.assertTrue(control.record_worker_errors(StringIO(many), StringIO()))
        self.assertFalse(control.record_worker_errors(StringIO(many + extra), StringIO()))
        self.assertFalse(control.record_worker_errors(
            StringIO(EVENT + EVENT.replace('Recursive update', 'unrelated error')), StringIO()))

    def classify(self, game='26.4', profile='fabric', *, recorded='fabric-terrain', error=ERROR, failure=None,
                 extra='', full=False):
        api = '0.169.4+26.4' if game == '26.4' else '0.170.1+26.4.1'
        version = '26.4.3' if game == '26.4' else '26.4.4-dev.1'
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp)
            versions = control.FULL if full else control.TERRAIN
            (path / 'console-generation.log').write_text(
                f'Loading Minecraft {game} with Fabric Loader 0.20.1\n- minecraft {game}\n- fabric-api {api}\n'
                + ''.join(f'- {mod} {pin}\n' for mod, pin in versions.items())
                + (f'- cardboard {version}\n' if profile == 'cardboard' else '') + error + extra)
            return control.known_control_failure(path, game, profile, set(versions),
                                                 failure or control.harness.ChunkGenerationFailure(), recorded)

    def test_exact_stack_is_bound_to_the_recorded_control(self):
        controls = [('26.4', 'fabric', False, 'zoc000'), ('26.4.1', 'fabric', False, 'zoc000'),
                    ('26.4', 'cardboard', False, 'bjg000'), ('26.4.1', 'fabric', True, 'bjl000')]
        for uid in ('zoc000', 'bjg000', 'bjl000', 'zzz000'):
            trace = EVENT.replace('redirect$zoc000$', f'redirect${uid}$')
            recorded = control.record_worker_errors(StringIO(trace), StringIO())
            for game, profile, full, expected in controls:
                with self.subTest(uid=uid, game=game, profile=profile, full=full):
                    self.assertEqual(self.classify(game, profile, full=full, recorded=recorded), uid == expected)
            for full in (False, True):
                self.assertFalse(self.classify('26.4.1', 'cardboard', full=full, recorded=recorded))
        mixed = ROOT + '\n' + WRAPPER + '\n' + EVENT.replace('redirect$zoc000$', 'redirect$bjg000$')
        self.assertFalse(control.record_worker_errors(StringIO(mixed), StringIO()))
        self.assertFalse(self.classify('26.4.1', full=True, recorded='fabric-full', extra='- lithium unexpected\n'))

    def test_full_fabric_reservation_and_resize_stacks(self):
        fixture = Path(__file__).with_name('terralith-full-reservation.jfr.txt').read_text()
        reserve, resize, wrapper, chunk = fixture.split('\n\n')

        def replay(raw):
            return control.record_worker_errors(StringIO(raw), StringIO())

        for root in (reserve, resize):
            raw = '\n'.join([root, wrapper, chunk])
            recorded = replay(raw)
            self.assertEqual(recorded, 'fabric-full')
            self.assertTrue(self.classify('26.4.1', full=True, recorded=recorded))
            self.assertFalse(self.classify('26.4.1', recorded=recorded))
            self.assertFalse(self.classify('26.4', full=True, recorded=recorded))
            self.assertFalse(self.classify('26.4.1', 'cardboard', full=True, recorded=recorded))
            self.assertFalse(self.classify('26.4.1', full=True, recorded=recorded, extra='- cardboard 26.4.4\n'))
            self.assertFalse(replay(raw.replace('line: 99', 'line: 71', 1)))
            self.assertFalse(replay(raw.replace('line: 99', 'line: 71')))
            lines = raw.splitlines(keepends=True)
            for i, line in enumerate(lines):
                if line.startswith('    '):
                    self.assertFalse(replay(''.join(lines[:i] + lines[i + 1:])), line)
        self.assertFalse(replay('\n'.join([resize, wrapper, chunk]).replace('line: 2568', 'line: 2569')))
        self.assertEqual(replay('\n'.join([reserve, wrapper, resize, wrapper, chunk])), 'fabric-full')

    def test_candidate_never_qualifies_and_only_pinned_controls_are_eligible(self):
        self.assertFalse(self.classify('26.4.1', 'cardboard'))
        self.assertFalse(self.classify('26.4.2'))
        self.assertTrue(self.classify('26.4.1'))
        self.assertTrue(self.classify('26.4'))
        self.assertTrue(self.classify('26.4', 'cardboard', recorded='cardboard-264'))
        self.assertFalse(self.classify('26.4', 'cardboard'))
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
