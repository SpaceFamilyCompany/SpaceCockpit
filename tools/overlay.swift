// 録画（drive-yyyyMMdd-HHmmss-SSS.mp4）に、ナビが残した記録（trace-*.txt）の枠とレーダーを重ねた動画を作る。
// trace は V2.2.3 から録画全体の割合で書く。それより前の trace は画面の割合なので、枠が少し下と横にずれる。
// 使い方: overlay <録画.mp4> <traceのフォルダ> <出力.mp4>
import AVFoundation
import CoreGraphics
import Foundation

let args = CommandLine.arguments
guard args.count == 4 else { print("使い方: overlay <録画.mp4> <traceのフォルダ> <出力.mp4>"); exit(2) }
let input = URL(fileURLWithPath: args[1]), traceDir = URL(fileURLWithPath: args[2]), output = URL(fileURLWithPath: args[3])

// 録画のファイル名から、始まりの時刻を出す（ナビと同じ地域の時刻）。
let name = input.deletingPathExtension().lastPathComponent
guard let m = name.range(of: #"\d{8}-\d{6}-\d{3}"#, options: .regularExpression) else { print("名前に時刻がない"); exit(2) }
let fmt = DateFormatter(); fmt.dateFormat = "yyyyMMdd-HHmmss-SSS"; fmt.locale = Locale(identifier: "en_US_POSIX")
guard let startDate = fmt.date(from: String(name[m])) else { print("時刻が読めない"); exit(2) }
let start = Int64(startDate.timeIntervalSince1970 * 1000)

struct Obj { let kind: Int; let l, t, r, b: CGFloat; let zone: Int }
var objs: [(Int64, [Obj])] = [], lanes: [(Int64, Int)] = []
let files = (try? FileManager.default.contentsOfDirectory(at: traceDir, includingPropertiesForKeys: nil)) ?? []
for f in files where f.lastPathComponent.hasPrefix("trace-") {
    guard let text = try? String(contentsOf: f, encoding: .utf8) else { continue }
    for line in text.split(separator: "\n") {
        let p = line.split(separator: " ", maxSplits: 1)
        guard p.count == 2, let at = Int64(p[0]) else { continue }
        if p[1].hasPrefix("LANE ") { lanes.append((at, Int(p[1].dropFirst(5)) ?? 0)); continue }
        var list: [Obj] = []
        for o in p[1].split(separator: ";") {
            let v = o.split(separator: ",").compactMap { Double($0) }
            if v.count == 6 { list.append(Obj(kind: Int(v[0]), l: v[1], t: v[2], r: v[3], b: v[4], zone: Int(v[5]))) }
        }
        objs.append((at, list))
    }
}
objs.sort { $0.0 < $1.0 }
print("記録 \(objs.count) 行、はみ出し \(lanes.count) 回")

let asset = AVURLAsset(url: input)
let sem = DispatchSemaphore(value: 0)
var track: AVAssetTrack?
Task { track = try? await asset.loadTracks(withMediaType: .video).first; sem.signal() }
sem.wait()
guard let vt = track else { print("映像がない"); exit(1) }
let reader = try AVAssetReader(asset: asset)
let ro = AVAssetReaderTrackOutput(track: vt, outputSettings: [kCVPixelBufferPixelFormatTypeKey as String: kCVPixelFormatType_32BGRA])
reader.add(ro)
var size = CGSize.zero
Task { size = (try? await vt.load(.naturalSize)) ?? .zero; sem.signal() }
sem.wait()
try? FileManager.default.removeItem(at: output)
let writer = try AVAssetWriter(outputURL: output, fileType: .mp4)
let wi = AVAssetWriterInput(mediaType: .video, outputSettings: [AVVideoCodecKey: AVVideoCodecType.h264,
    AVVideoWidthKey: Int(size.width), AVVideoHeightKey: Int(size.height)])
wi.expectsMediaDataInRealTime = false
let ad = AVAssetWriterInputPixelBufferAdaptor(assetWriterInput: wi, sourcePixelBufferAttributes: nil)
writer.add(wi)
reader.startReading(); writer.startWriting(); writer.startSession(atSourceTime: .zero)

func color(_ o: Obj) -> CGColor {
    if o.zone == 2 { return CGColor(red: 1, green: 0.23, blue: 0.19, alpha: 1) }
    if o.zone == 1 { return CGColor(red: 1, green: 0.84, blue: 0.04, alpha: 1) }
    switch o.kind { case 0: return CGColor(red: 1, green: 0.23, blue: 0.19, alpha: 1)
    case 1: return CGColor(red: 0.3, green: 0.9, blue: 0.4, alpha: 1)
    default: return CGColor(red: 0.2, green: 0.85, blue: 1, alpha: 1) }
}
// 近い記録（前後0.4秒以内）を探す。
func nearest(_ t: Int64) -> [Obj] {
    var lo = 0, hi = objs.count
    while lo < hi { let mid = (lo + hi) / 2; if objs[mid].0 < t { lo = mid + 1 } else { hi = mid } }
    var best: [Obj] = [], gap = Int64(400)
    for i in [lo - 1, lo] where i >= 0 && i < objs.count { let g = abs(objs[i].0 - t); if g < gap { gap = g; best = objs[i].1 } }
    return best
}
var frames = 0, marked = 0
while let sb = ro.copyNextSampleBuffer() {
    guard let pb = CMSampleBufferGetImageBuffer(sb) else { continue }
    let pts = CMSampleBufferGetPresentationTimeStamp(sb)
    let wall = start + Int64(pts.seconds * 1000)
    CVPixelBufferLockBaseAddress(pb, [])
    let w = CGFloat(CVPixelBufferGetWidth(pb)), h = CGFloat(CVPixelBufferGetHeight(pb))
    if let ctx = CGContext(data: CVPixelBufferGetBaseAddress(pb), width: Int(w), height: Int(h), bitsPerComponent: 8,
        bytesPerRow: CVPixelBufferGetBytesPerRow(pb), space: CGColorSpaceCreateDeviceRGB(),
        bitmapInfo: CGImageAlphaInfo.premultipliedFirst.rawValue | CGBitmapInfo.byteOrder32Little.rawValue) {
        ctx.translateBy(x: 0, y: h); ctx.scaleBy(x: 1, y: -1)   // 上を0にする
        let list = nearest(wall)
        if !list.isEmpty { marked += 1 }
        let d = h / 360
        for o in list {
            ctx.setStrokeColor(color(o)); ctx.setLineWidth((o.zone > 0 ? 3 : 2) * d)
            ctx.stroke(CGRect(x: o.l * w, y: o.t * h, width: (o.r - o.l) * w, height: (o.b - o.t) * h))
        }
        // 車線レーダー（左上）。アプリの Radar.java と同じものさし。
        let pw = 110 * d, ph = 165 * d, x0 = 12 * d, y0 = 52 * d
        ctx.setFillColor(CGColor(gray: 0, alpha: 0.55)); ctx.fill(CGRect(x: x0, y: y0, width: pw, height: ph))
        let laneW = pw / 3.4, cx = x0 + pw / 2, base = y0 + ph - 14 * d, top = y0 + 8 * d
        func ly(_ m: CGFloat) -> CGFloat { base - (base - top) * sqrt(min(m, 50) / 50) }
        func meters(_ b: CGFloat) -> CGFloat { let v = min(1, b) - 0.589; return v <= 0.001 ? 1000 : 1.185 / v }
        func laneOf(_ o: Obj) -> CGFloat { ((o.l + o.r) / 2 - 0.47) / max(min(1, o.b) - 0.589, 0.01) * 0.69 }
        for (half, far, c) in [(0.55, 25.0, CGColor(red: 1, green: 0.84, blue: 0.04, alpha: 0.8)), (1.3, 7.0, CGColor(red: 1, green: 0.84, blue: 0.04, alpha: 0.8)), (0.55, 12.0, CGColor(red: 1, green: 0.23, blue: 0.19, alpha: 0.9))] {
            ctx.setStrokeColor(c); ctx.setLineWidth(1.5 * d)
            ctx.stroke(CGRect(x: cx - half * laneW, y: ly(far), width: 2 * half * laneW, height: base - ly(far)))
        }
        ctx.setStrokeColor(CGColor(gray: 1, alpha: 0.5))
        for lx in [-1.5, -0.5, 0.5, 1.5] { ctx.move(to: CGPoint(x: cx + lx * laneW, y: top)); ctx.addLine(to: CGPoint(x: cx + lx * laneW, y: base)); ctx.strokePath() }
        for o in list {
            let m = meters(o.b), ln = laneOf(o)
            if m > 50 || abs(ln) > 1.7 { continue }
            let s = 6 * d
            ctx.setFillColor(color(o))
            ctx.fillEllipse(in: CGRect(x: cx + ln * laneW - s, y: ly(m) - s, width: 2 * s, height: 2 * s))
        }
        if let lane = lanes.last(where: { $0.0 <= wall && wall - $0.0 < 1500 }) {
            ctx.setFillColor(lane.1 >= 2 ? CGColor(red: 1, green: 0.23, blue: 0.19, alpha: 0.8) : CGColor(red: 1, green: 0.84, blue: 0.04, alpha: 0.8))
            ctx.fill(CGRect(x: 0, y: h - 12 * d, width: w, height: 12 * d))
        }
    }
    CVPixelBufferUnlockBaseAddress(pb, [])
    while !wi.isReadyForMoreMediaData { usleep(2000) }
    ad.append(pb, withPresentationTime: pts)
    frames += 1
}
wi.markAsFinished()
writer.finishWriting { sem.signal() }
sem.wait()
print("できた: \(frames) コマ、枠を重ねたコマ \(marked)  → \(output.path)")
