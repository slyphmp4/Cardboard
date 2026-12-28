"""Narrow classification of the recorded Terralith defect on unpatched controls only."""
import re

import port263_hardening as harness

TEMPLATES = 'net.minecraft.world.level.levelgen.structure.templatesystem.'
# Ordered frames from the 26.4 Fabric recording in run 52259785208. Require both
# manager calls in one exception, not independent substrings across a recording.
REENTRY = (
    'java.util.concurrent.ConcurrentHashMap.computeIfAbsent',
    TEMPLATES + 'StructureTemplateManager.get',
    'net.minecraft.world.level.chunk.ChunkGenerator.createStructuresForSets',
    'java.util.concurrent.CompletableFuture$AsyncSupply.run',
    'java.util.concurrent.ForkJoinPool.helpAsyncBlocker',
    'java.util.concurrent.CompletableFuture.join',
    'com.mojang.datafixers.types.Type.rewrite',
    'net.minecraft.util.datafix.DataFixTypes.updateToCurrentVersion',
    TEMPLATES + 'loader.TemplateSource.readStructure',
    TEMPLATES + 'StructureTemplateManager.tryLoad',
    'java.util.concurrent.ConcurrentHashMap.computeIfAbsent',
    TEMPLATES + 'StructureTemplateManager.get',
)


def reentrant_template_event(event):
    if ('  message = "Recursive update"\n' not in event
            or '  thrownClass = java.lang.IllegalStateException (classLoader = bootstrap)\n' not in event
            or not re.search(r'^  eventThread = "Worker-Main-\d+" \(javaThreadId = \d+\)$', event, re.M)):
        return False
    frames = iter(re.findall(r'^    ([\w.$<>]+)\(.*\) line: \d+$', event, re.M))
    return all(method in frames for method in REENTRY)


def record_worker_errors(raw, log):
    """Keep reading after the diagnostic limit. A different failed task blocks classification."""
    event = []
    count = 0
    matched = False
    unexpected = False
    for line in raw:
        if line.strip() == 'jdk.JavaExceptionThrow {':
            event = []
        event.append(line)
        if line.strip() != '}':
            continue
        block = ''.join(event)
        event.clear()
        if '  message = "Recursive update"\n' in block:
            if reentrant_template_event(block):
                matched = True
            else:
                unexpected = True
        elif ('thrownClass = java.lang.IllegalStateException ' in block and 'eventThread = "Worker-Main-' in block
              and not ('  message = "Requested chunk unavailable during world generation"\n' in block
                       and 'WorldGenRegion.getChunk(' in block)):
            unexpected = True
        # CompletionException is how the chunk scheduler receives a failed structure start.
        if ('thrownClass = java.util.concurrent.CompletionException ' in block
                and 'eventThread = "Worker-Main-' in block
                and '  message = "java.lang.IllegalStateException: Recursive update"\n' not in block):
            unexpected = True
        important = 'Recursive update' in block or 'WorldGenRegion.getChunk' in block
        if important or (count < 30 and ('StructureTemplateManager.' in block or 'ChunkGenerator.create' in block)):
            log.write(block)
            count += 1
    return matched and not unexpected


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
