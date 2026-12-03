// 録画（drive-yyyyMMdd-HHmmss-SSS.mp4）に、ナビが残した記録（trace-*.txt）の枠とレーダーを重ねた動画を作る。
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
        // レーダー（左上）。アプリと同じ：角度＝(中心x−0.5)×90度、距離＝下の位置から。
        let ox = 70 * d, oy = 100 * d, rad = 60 * d
        ctx.setFillColor(CGColor(gray: 0, alpha: 0.45))
        ctx.move(to: CGPoint(x: ox, y: oy)); ctx.addArc(center: CGPoint(x: ox, y: oy), radius: rad,
            startAngle: -.pi / 2 - .pi / 4, endAngle: -.pi / 2 + .pi / 4, clockwise: false); ctx.fillPath()
        for (rng, deg, c) in [(0.5, 25.0, CGColor(red: 1, green: 0.84, blue: 0.04, alpha: 0.3)), (0.25, 15.0, CGColor(red: 1, green: 0.23, blue: 0.19, alpha: 0.45))] {
            let rr = (0.12 + 0.88 * rng) * rad, a = deg * .pi / 180
            ctx.setFillColor(c); ctx.move(to: CGPoint(x: ox, y: oy))
            ctx.addArc(center: CGPoint(x: ox, y: oy), radius: rr, startAngle: -.pi / 2 - a, endAngle: -.pi / 2 + a, clockwise: false); ctx.fillPath()
        }
        for o in list {
            let deg = ((o.l + o.r) / 2 - 0.5) * 90 * .pi / 180
            let rng = max(0, min(1, (1 - o.b) / (1 - 0.45)))
            let dist = (0.12 + 0.88 * rng) * rad, s = (o.zone > 0 ? 6 : 4) * d
            ctx.setFillColor(color(o))
            ctx.fillEllipse(in: CGRect(x: ox + sin(deg) * dist - s / 2, y: oy - cos(deg) * dist - s / 2, width: s, height: s))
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
