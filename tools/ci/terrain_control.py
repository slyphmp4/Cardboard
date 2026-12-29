"""Narrow classification of the recorded Terralith defect on unpatched controls only."""
import hashlib
import re

import port263_hardening as harness

# Exact stacks from the two Fabric references in 52266116136/18039127633
# and the three unpatched controls in 52370737147/18082786585. Mixin assigns
# a different class UID to Lithostitched's redirect in each configuration.
# Keep separate full-frame digests. Never rewrite a method name in a trace.
TERRAIN = {'terralith': '3.0.0+26.4', 'lithostitched': '2.0.9'}
FULL = {**TERRAIN, 'ferritecore': '9.0.0', 'alternate-current': '1.9.0',
        'scalablelux': '0.3.0-alpha.0.11+26.4.1', 'lithium': '0.27.1+mc26.4'}
REFERENCES = {
    ('26.4', 'fabric', frozenset(TERRAIN)): 'fabric-terrain',
    ('26.4.1', 'fabric', frozenset(TERRAIN)): 'fabric-terrain',
    ('26.4', 'cardboard', frozenset(TERRAIN)): 'cardboard-264',
    ('26.4.1', 'fabric', frozenset(FULL)): 'fabric-full',
}

# SHA-256 includes method signatures, line numbers and the last LF. Only the
# event header with time and worker identity is outside the stack digest.
FABRIC_TERRAIN_WRAP_83 = '0b4b3ae2c75e24f4df60fa1b6ee4a1785230b53611c26008e1aa0ce00d660076'
FABRIC_TERRAIN_WRAP_48 = '8fc1b789a845ee09e60d00e575b3be8ca4dc6843ab19208ddb0f85e17b3163d4'
CARDBOARD_264_WRAP_83 = '6c7a56b34b135be73a616f5003540724fdd68e003d2c4add948dfd02c361e8f6'
CARDBOARD_264_WRAP_48 = '020a1d79564b4b5606f812e24623bf6c4089ad99e54cbc775d03ce78b9b0f49f'
FABRIC_FULL_WRAP_83 = 'f6c936a6846341154287bbe67bf7609a133c20d5e1d332407f9488ade0676772'
FABRIC_FULL_WRAP_48 = 'eadcb558d5cd513881b046df8f2aa5362f7a9373dc08616769861008fd74527f'
# 52458922039 / 18119362937, hybrid-control-2-full-fabric only.
# StructureSet line 99, with ReservationNode in computeIfAbsent or transfer.
FABRIC_FULL_WRAP_99 = '400718610eb2895d9fcf101b2a4c2e2a27d31df284d9277550449ad90fc1c6de'
REENTRY_TO_WRAPPER = {
    '3db2ee4721cd8f6ffc10147501bc9c02a746c06673545ff80c1dd4f81dfdc1d6':
        ('fabric-full', FABRIC_FULL_WRAP_99),
    '9835b464ddde9f531be84d25cf63374b9211c75d6ad7088c7fdfb01086b3e90f':
        ('fabric-full', FABRIC_FULL_WRAP_99),
    'd05e642af0f3ea4bc22370ef04bb68675e52a9ca0f37eb170dadf8acaecba9a7':
        ('fabric-terrain', FABRIC_TERRAIN_WRAP_83),
    '0e108285544b25281afbc94e696450fc57184a43fc3392b36c9743f047418c5c':
        ('fabric-terrain', FABRIC_TERRAIN_WRAP_83),
    'edbd351ebb12d0d599f2890376b9acdaf45570183cec854097e34a0372ad5d46':
        ('fabric-terrain', FABRIC_TERRAIN_WRAP_83),
    'c4bba128ad4be4eb3e5c3b7f9c15e7454e3c4b2d1223fd99f6ba30fcbeb9a2fb':
        ('fabric-terrain', FABRIC_TERRAIN_WRAP_48),
    '1a015d51776cfc697db76e6c4665117a522eac88e0528eecc58a94ca845da27d':
        ('cardboard-264', CARDBOARD_264_WRAP_83),
    '1b5624a44c50dc5859e4fa4e202fe9d72a6176f46b04394236a644894b61a8b8':
        ('cardboard-264', CARDBOARD_264_WRAP_83),
    'b66fe9e487954ef65614ba78aee7ddab45aa67938086203f3eee1289abc8f451':
        ('cardboard-264', CARDBOARD_264_WRAP_83),
    '0af0f33caa7e45e2e502f5acb0e905ace0ae0fefb0fc3f57433fa89c83d0be39':
        ('cardboard-264', CARDBOARD_264_WRAP_48),
    '956e5ea326646cd66ede545efbee13fa3c9567774047077e4b1385689b719da4':
        ('fabric-full', FABRIC_FULL_WRAP_83),
    'b025836161b4ec055d2a5b4ee68e0030a405450b247b4c2cad1f3fae9a00ac94':
        ('fabric-full', FABRIC_FULL_WRAP_83),
    '30662f163a0aaa6b9011df8bde81fa6bf8e1bd589d02a2f574771af416e0edb0':
        ('fabric-full', FABRIC_FULL_WRAP_83),
    'dc290e5a3336385e57ed0493e9bed316a132821f55d684d02c5954779a29956f':
        ('fabric-full', FABRIC_FULL_WRAP_48),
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
    reference = None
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
            label, wrapper = REENTRY_TO_WRAPPER.get(digest, (None, None))
            if worker.groups() in pending or not label or reference not in (None, label):
                unexpected = True
            else:
                reference = label
                pending[worker.groups()] = wrapper
        elif completion and '  message = "java.lang.IllegalStateException: Recursive update"\n' in block:
            if pending.pop(worker.groups(), None) != digest:
                unexpected = True
        elif (illegal and '  message = "Requested chunk unavailable during world generation"\n' in block
              and digest == MISSING_CHUNK and reference and not pending):
            chunk = True
        else:
            unexpected = True
    return reference if chunk and not (event or pending or unexpected) else None


def known_control_failure(folder, game, profile, expected, failure, recorded):
    if not recorded or not isinstance(failure, harness.ChunkGenerationFailure):
        return False
    if recorded != REFERENCES.get((game, profile, frozenset(expected))):
        return False
    if list((folder / 'crash-reports').glob('*')):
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
            or any(versions.get(name) != FULL[name] for name in expected)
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
