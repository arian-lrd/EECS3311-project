"""Export real GUI footage with explicit idle-wait/continuation provenance.

A timed-out initial recording can be joined to a separately recorded saved scan
snapshot and remaining chapters. Raw footage and chapter logs stay in target/.
No application output is generated, replaced, or accelerated by this exporter.
"""
import argparse
import hashlib
import json
import re
import subprocess
from pathlib import Path


def source(directory):
    raw = json.loads((directory / 'chapters.json').read_text())
    video = directory / 'supplemental-gui-demo.webm'
    if not video.exists():
        candidates = list(directory.glob('page@*.webm'))
        if len(candidates) != 1:
            raise ValueError(f'Cannot identify raw video in {directory}')
        video = candidates[0]
    return raw, video


def require_footage(ffmpeg, video, seconds):
    """Do not publish timestamps beyond frames actually written by the recorder."""
    check = subprocess.run([ffmpeg, '-hide_banner', '-i', str(video), '-c', 'copy', '-f', 'null', '-'], capture_output=True, text=True)
    times = re.findall(r'time=(\d+):(\d+):([\d.]+)', check.stderr)
    if not times:
        raise ValueError(f'Cannot verify encoded footage duration: {video}')
    hours, minutes, secs = times[-1]
    available = int(hours)*3600 + int(minutes)*60 + float(secs)
    if available < seconds:
        raise ValueError(f'Video encoder has written only {available:.2f}s; {seconds}s required: {video}')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('recording', type=Path)
    parser.add_argument('--continuation', type=Path)
    parser.add_argument('--ffmpeg', default='ffmpeg')
    parser.add_argument('--output', type=Path, default=Path('docs/stage-2/supplemental-gui-demo.mp4'))
    parser.add_argument('--index', type=Path, default=Path('docs/stage-2/supplemental-gui-index.json'))
    args = parser.parse_args()
    raw, video = source(args.recording)
    chapters = raw['chapters']
    scan = next(c for c in chapters if c['id'] == 'F14')
    command = [args.ffmpeg, '-hide_banner', '-loglevel', 'error', '-y', '-i', str(video)]
    sources = [(args.recording, raw, video)]
    edited = []
    if args.continuation:
        tail, tail_video = source(args.continuation)
        if chapters[-1] != scan or scan['status'] != 'failed' or 'Timeout' not in scan.get('error', ''):
            raise ValueError('Continuation export requires the recorded F14 navigation timeout.')
        tail_chapters = tail['chapters']
        omitted_tail = []
        if tail_chapters[-1]['id'] == 'F01 / F10' and tail_chapters[-1]['status'] == 'failed':
            omitted_tail = [tail_chapters[-1]]
            tail_chapters = tail_chapters[:-1]
        if any(c['status'] != 'passed' for c in chapters[:-1] + tail_chapters):
            raise ValueError('All other recorded chapters must pass their actual UI assertions.')
        prefix = scan['seconds'] + 12
        tail_end = tail_chapters[-1]['endSeconds']
        require_footage(args.ffmpeg, video, prefix)
        require_footage(args.ffmpeg, tail_video, tail_end)
        command[5:5] = ['-t', str(prefix)]
        command += ['-t', str(tail_end), '-i', str(tail_video), '-filter_complex', f'[0:v]trim=end={prefix},setpts=PTS-STARTPTS[first];[1:v]trim=end={tail_end},setpts=PTS-STARTPTS[last];[first][last]concat=n=2:v=1:a=0[edited]', '-map', '[edited]']
        for c in chapters[:-1]:
            edited.append(dict(c, source='initial', originalStartSeconds=c['seconds'], originalEndSeconds=c['endSeconds']))
        for c in tail_chapters:
            item = dict(c, source='continuation', originalStartSeconds=c['seconds'], originalEndSeconds=c['endSeconds'], seconds=prefix+c['seconds'], endSeconds=prefix+c['endSeconds'])
            if c['id'] == 'F11 / F08 / F16':
                item['verification'] = 'Drafting, approval, matching, and the tester result were exercised in the GUI. Delivery of the specific manual-observation lesson was verified by a rendered-DOM assertion; its entry was below the visible viewport. The final view visibly shows other draft and approved lesson states.'
            if c['id'] == 'F14':
                item['seconds'] = scan['seconds']
                item['status'] = 'progress_observed'
                item['originalSegments'] = [{'source': 'initial', 'startSeconds': scan['seconds'], 'endSeconds': prefix}, {'source': 'continuation', 'startSeconds': c['seconds'], 'endSeconds': c['endSeconds']}]
                item['coverageStatus'] = 'RUNNING at the recorded snapshot; complete coverage is not claimed'
            edited.append(item)
        duration = prefix + tail_end
        editing = {'description': f'The initial recording shows the actual scan start. Its 600-second browser navigation wait timed out while the server continued scanning. Only its first {prefix} seconds are used, followed chronologically by a separate recording of saved RUNNING scan progress and completed GUI interactions. Idle waiting and the unrecorded gap are omitted; no result is substituted or sped up.', 'initialRetainedIntervalSeconds': [0, prefix], 'continuationRetainedIntervalSeconds': [0, tail_end], 'initialNavigationError': scan['error'], 'continuationRecordedAt': tail['recordedAt'], 'omittedIncompleteTailChapters': omitted_tail}
        sources.append((args.continuation, tail, tail_video))
    else:
        if any(c['status'] != 'passed' for c in chapters):
            raise ValueError('A failed recording needs a successful, explicitly identified continuation.')
        if not scan.get('coverageStatus', '').startswith('COMPLETED') or len(scan.get('witnessedPaths', [])) != 7:
            raise ValueError('A fresh publication requires completed focused coverage with seven actual witness paths.')
        require_footage(args.ffmpeg, video, raw['durationSeconds'] - 1)
        cut_start = scan.get('scanSubmittedSeconds', scan['seconds']) + 8
        cut_end = scan.get('completionObservedSeconds', scan['endSeconds'] - 6) - 2
        omitted = max(0, cut_end - cut_start) if cut_end - cut_start > 15 else 0
        if omitted:
            command += ['-filter_complex', f'[0:v]trim=end={cut_start},setpts=PTS-STARTPTS[first];[0:v]trim=start={cut_end},setpts=PTS-STARTPTS[last];[first][last]concat=n=2:v=1:a=0[edited]', '-map', '[edited]']
        def mapped(t):
            return t if not omitted or t <= cut_start else (cut_start if t < cut_end else t-omitted)
        for c in chapters:
            item = dict(c, originalStartSeconds=c['seconds'], originalEndSeconds=c['endSeconds'], seconds=mapped(c['seconds']), endSeconds=mapped(c['endSeconds']))
            if 'progress' in item:
                item['progress'] = [dict(p, originalSeconds=p['seconds'], seconds=mapped(p['seconds']), includedInVideo=not (omitted and cut_start < p['seconds'] < cut_end)) for p in item['progress']]
            for event in ['scanSubmittedSeconds', 'completionObservedSeconds']:
                if event in item:
                    item['original'+event[0].upper()+event[1:]] = item[event]
                    item[event] = mapped(item[event])
            edited.append(item)
        duration = raw['durationSeconds'] - omitted
        editing = {'description': 'Only the middle automatic-scan progress interval was omitted. The start, terminal result and complete evidence walkthrough, and all remaining interactions stay in chronological order at their original speed. Saved intermediate counts remain in the index with an includedInVideo flag.', 'omittedOriginalIntervalSeconds': [cut_start, cut_end] if omitted else None, 'omittedSeconds': omitted}
    command += ['-an', '-c:v', 'libx264', '-preset', 'fast', '-crf', '22', '-pix_fmt', 'yuv420p', '-movflags', '+faststart', str(args.output)]
    args.output.parent.mkdir(parents=True, exist_ok=True)
    subprocess.run(command, check=True)
    result = {'recordedAt': raw['recordedAt'], 'video': args.output.name, 'mode': raw['mode'], 'browsers': raw.get('browsers', {}), 'applicationJarSha256': raw.get('applicationJarSha256'), 'modelStatus': 'Java fallback; local model deliberately disabled', 'durationSecondsApproximate': duration, 'editing': editing,
              'sourceRecordings': [{'directory': str(d), 'video': p.name, 'sha256': hashlib.sha256(p.read_bytes()).hexdigest(), 'recordedAt': r['recordedAt'], 'rawChapterDurationSeconds': r['durationSeconds']} for d, r, p in sources],
              'limitations': ['No spoken narration; visible feature labels and explanations are captions.', ('F14 shows saved RUNNING progress with incomplete/error cases; the overall scan was not complete at that recorded snapshot.' if args.continuation else 'F14 completes the explicitly focused XSS navigation: seven exercises and comparison controls. This does not claim coverage of the whole Harbor Desk site.'), 'F15 demonstrates one-run synthetic bearer input only; private interactive sign-in is not shown.', 'Only synthetic fixtures and loopback services are used. A negative result does not prove safety.'], 'chapters': edited}
    snapshot = (args.continuation or args.recording) / 'automatic-scan.txt'
    if snapshot.exists():
        snapshot_output = args.index.with_name('supplemental-gui-scan-snapshot.txt')
        snapshot_output.write_text(snapshot.read_text())
        result['automaticScanSnapshot'] = snapshot_output.name
    attempts = (args.continuation or args.recording) / 'automatic-scan-attempts.json'
    if attempts.exists():
        attempts_output = args.index.with_name('supplemental-gui-scan-attempts.json')
        attempts_output.write_text(attempts.read_text())
        result['automaticScanAttempts'] = attempts_output.name
    args.index.write_text(json.dumps(result, indent=2) + '\n')
    print(json.dumps({'video': str(args.output), 'index': str(args.index), 'durationSecondsApproximate': duration, 'chapters': [{'id': c['id'], 'seconds': c['seconds'], 'endSeconds': c['endSeconds'], 'status': c['status']} for c in edited]}, indent=2))


if __name__ == '__main__':
    main()
