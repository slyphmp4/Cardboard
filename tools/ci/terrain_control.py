"""Narrow classification of the recorded Terralith defect on unpatched controls only."""
import hashlib
import re

import port263_hardening as harness

# Both unpatched Fabric references from run 52266116136, artifact 18039127633.
# Hash every frame printed by JFR, including signatures, line numbers and the
# last LF. Timestamps and worker identities vary between launches. Each root
# must be wrapped on the same worker, then followed by the missing chunk.
WRAP_83 = '0b4b3ae2c75e24f4df60fa1b6ee4a1785230b53611c26008e1aa0ce00d660076'
WRAP_48 = '8fc1b789a845ee09e60d00e575b3be8ca4dc6843ab19208ddb0f85e17b3163d4'
REENTRY_TO_WRAPPER = {
    'd05e642af0f3ea4bc22370ef04bb68675e52a9ca0f37eb170dadf8acaecba9a7': WRAP_83,
    '0e108285544b25281afbc94e696450fc57184a43fc3392b36c9743f047418c5c': WRAP_83,
    'edbd351ebb12d0d599f2890376b9acdaf45570183cec854097e34a0372ad5d46': WRAP_83,
    'c4bba128ad4be4eb3e5c3b7f9c15e7454e3c4b2d1223fd99f6ba30fcbeb9a2fb': WRAP_48,
}
MISSING_CHUNK = 'f559cb771aca734c4fb6569f580bc9441727583b47c603dee36dd77b1fc4e931'
WORKER = re.compile(r'^  eventThread = "(Worker-Main-\d+)" \(javaThreadId = (\d+)\)$', re.M)


def frame_digest(event):
    _, marker, trace = event.partition('  stackTrace = [\n')
    end = '  ]\n}\n'
    if marker and trace.endswith(end):
        return hashlib.sha256(trace[:-len(end)].encode('utf-8')).hexdigest()


def record_worker_errors(raw, log):
    """Keep reading after the diagnostic limit. A different failed task blocks classification."""
    event = []
    count = 0
    pending = {}
    matched = False
    chunk = False
    unexpected = False
    for line in raw:
        if line.strip() == 'jdk.JavaExceptionThrow {':
            if event:
                unexpected = True
            event = [line]
            continue
        if not event:
            continue
        event.append(line)
        if line.strip() != '}':
            continue
        block = ''.join(event)
        event.clear()
        important = 'Recursive update' in block or 'WorldGenRegion.getChunk' in block
        if important or (count < 30 and ('StructureTemplateManager.' in block or 'ChunkGenerator.create' in block)):
            log.write(block)
            count += 1
        worker = WORKER.search(block)
        illegal = '  thrownClass = java.lang.IllegalStateException (classLoader = bootstrap)\n' in block
        completion = '  thrownClass = java.util.concurrent.CompletionException (classLoader = bootstrap)\n' in block
        if not (worker and (illegal or completion)) and 'Recursive update' not in block:
            continue
        digest = frame_digest(block)
        if not worker or not digest or chunk:
            unexpected = True
        elif illegal and '  message = "Recursive update"\n' in block:
            if worker.groups() in pending or digest not in REENTRY_TO_WRAPPER:
                unexpected = True
            else:
                pending[worker.groups()] = REENTRY_TO_WRAPPER[digest]
        elif completion and '  message = "java.lang.IllegalStateException: Recursive update"\n' in block:
            if pending.pop(worker.groups(), None) != digest:
                unexpected = True
            else:
                matched = True
        elif (illegal and '  message = "Requested chunk unavailable during world generation"\n' in block
              and digest == MISSING_CHUNK and matched and not pending):
            chunk = True
        else:
            unexpected = True
    return chunk and not (event or pending or unexpected)


def known_control_failure(folder, game, profile, expected, failure, recorded):
    if not recorded or not isinstance(failure, harness.ChunkGenerationFailure):
        return False
    if (game, profile) not in {('26.4', 'fabric'), ('26.4', 'cardboard'), ('26.4.1', 'fabric')}:
        return False
    if not {'terralith', 'lithostitched'} <= expected or list((folder / 'crash-reports').glob('*')):
        return False
    path = folder / 'console-generation.log'
    if not path.is_file():
        return False
    text = path.read_text(errors='replace')
    if f'Loading Minecraft {game} with Fabric Loader 0.20.1\n' not in text or 'Done (' in text:
        return False
    versions = dict(re.findall(r'^[ \t]*- ([\w.-]+) (\S+)$', text, re.M))
    api = '0.169.4+26.4' if game == '26.4' else '0.170.1+26.4.1'
    controls = {mod['name'].split()[0].lower() for mod in harness.LOCK['hybrid'] + harness.LOCK['performance']}
    if (versions.get('minecraft') != game or versions.get('fabric-api') != api
            or versions.get('terralith') != '3.0.0+26.4' or versions.get('lithostitched') != '2.0.9'
            or versions.get('cardboard') != ('26.4.3' if profile == 'cardboard' else None)
            or (versions.keys() & controls) != expected or 'c2me' in versions):
        return False
    errors = [line for line in text.splitlines() if harness.CONSOLE_PROBLEM.search(line)
              or 'Caused by:' in line or 'Suppressed:' in line or 'Error:' in line]
    return (len(errors) == 3
            and re.fullmatch(r'\[\d\d:\d\d:\d\d\] \[Worker-Main-(\d+)/ERROR\]: Caught exception in thread '
                             r'Thread\[#\d+,Worker-Main-\1,5,main\]', errors[0]) is not None
            and errors[1] == 'net.minecraft.ReportedException: Exception generating new chunk'
            and errors[2] == 'Caused by: java.lang.IllegalStateException: Requested chunk unavailable during world generation'
            and 'WorldGenRegion.getChunk(WorldGenRegion.java:149)' in text
            and 'ChunkGenerator.createReferences(ChunkGenerator.java:552)' in text
            and 'ChunkStatusTasks.generateStructureReferences(ChunkStatusTasks.java:70)' in text)
