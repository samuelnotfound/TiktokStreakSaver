import SwiftUI

// SwiftUI adaptation of the sky and flame in Feener (MIT).
struct DayScene: View {
    let complete: Bool
    var compact = false
    @EnvironmentObject private var store: StreakStore
    var body: some View {
        TimelineView(.periodic(from: Date(), by: 60)) { context in
            let hour = Calendar.current.component(.hour, from: context.date)
            let night = hour < 6 || hour >= 20
            let dusk = hour >= 17 && hour < 20
            let top = night ? Color(red: 0.04, green: 0.08, blue: 0.18) : dusk ? Color.indigo : Color.blue
            let bottom = night ? Color.indigo : dusk ? Color.orange : Color(red: 0.76, green: 0.91, blue: 1)
            GeometryReader { geo in
                let w = geo.size.width
                let h = geo.size.height
                ZStack {
                    LinearGradient(colors: [top, bottom], startPoint: .top, endPoint: .bottom)
                    Circle().fill(night ? Color.white : .yellow)
                        .frame(width: h*0.24).position(x: w*0.68, y: h*0.45)
                    ForEach(0..<2) { i in
                        Image(systemName: "cloud.fill").font(.system(size: 40))
                            .foregroundStyle(.white.opacity(night ? 0.12 : 0.82))
                            .position(x: w*(i == 0 ? 0.17 : 0.87), y: h*(i == 0 ? 0.54 : 0.68))
                        Ellipse().fill((night ? Color.black : Color.orange).opacity(0.35))
                            .frame(width: w*1.2, height: h*0.65)
                            .position(x: i == 0 ? w*0.12 : w*0.88, y: h*1.07)
                    }
                    Ellipse().fill(Color(uiColor: .systemGroupedBackground))
                        .frame(width: w*1.5, height: h*0.72).position(x: w*0.5, y: h*1.22)
                    FlameFace(complete: complete)
                        .frame(width: h*0.54, height: h*0.61).position(x: w/2, y: h*0.61)
                    if !compact {
                        HStack {
                            Text(context.date, style: .time).font(.headline.monospacedDigit())
                            Spacer()
                            if !store.accountName.isEmpty { Text(store.accountName).font(.subheadline.bold()).lineLimit(1) }
                            AccountPhoto()
                        }
                        .foregroundStyle(.white).padding(.horizontal).padding(.top, 10)
                        .frame(maxHeight: .infinity, alignment: .top)
                    }
                }.clipped()
            }
        }
        .frame(height: compact ? 110 : 216)
    }
}

private struct FlameFace: View {
    let complete: Bool
    var body: some View {
        Canvas { ctx, size in
            ctx.scaleBy(x: size.width / 240, y: size.height / 270)
            var flame = Path()
            flame.move(to: CGPoint(x: 104, y: 4))
            func curve(_ x: CGFloat, _ y: CGFloat, _ a: CGFloat, _ b: CGFloat, _ c: CGFloat, _ d: CGFloat) {
                flame.addCurve(to: CGPoint(x: x, y: y), control1: CGPoint(x: a, y: b), control2: CGPoint(x: c, y: d))
            }
            curve(187,116,150,22,184,62)
            curve(200,86,195,109,200,99)
            curve(223,168,215,108,223,138)
            curve(121,262,223,226,179,262)
            curve(18,168,62,262,18,226)
            curve(42,80,18,134,36,116)
            curve(68,114,56,88,64,100)
            curve(104,4,76,78,124,58)
            ctx.fill(flame, with: .linearGradient(Gradient(colors: [.red,.orange,.yellow]), startPoint: .zero, endPoint: CGPoint(x: 120, y: 260)))
            ctx.fill(Path(ellipseIn: CGRect(x: 43,y: 121,width: 154,height: 130)), with: .color(Color(red: 1, green: 0.89, blue: 0.42)))
            let ink = GraphicsContext.Shading.color(Color(red: 0.28,green: 0.12,blue: 0.07))
            for x in [CGFloat(88), CGFloat(152)] {
                if complete {
                    var eye = Path()
                    eye.move(to: CGPoint(x:x-10,y:187))
                    eye.addQuadCurve(to: CGPoint(x:x+10,y:187), control: CGPoint(x:x,y:168))
                    ctx.stroke(eye, with: ink, lineWidth: 7)
                } else {
                    ctx.fill(Path(ellipseIn: CGRect(x:x-8,y:170,width:16,height:23)), with: ink)
                }
            }
            var smile = Path()
            smile.move(to: CGPoint(x:101,y:206))
            smile.addQuadCurve(to: CGPoint(x:139,y:206), control: CGPoint(x:120,y:226))
            ctx.stroke(smile, with: ink, style: StrokeStyle(lineWidth: 7, lineCap: .round))
        }.accessibilityHidden(true)
    }
}

struct AccountPhoto: View {
    var size: CGFloat = 38
    @EnvironmentObject private var store: StreakStore
    var body: some View {
        Group {
            if let data = store.photo, let image = UIImage(data: data) {
                Image(uiImage: image).resizable().scaledToFill()
            } else { Image(systemName: "person.crop.circle.fill").resizable() }
        }.frame(width: size, height: size).clipShape(Circle()).accessibilityLabel("TikTok account")
    }
}

struct ProgressCalendar: View {
    let history: [StreakRunResult]
    private var calendar: Calendar { .current }
    private var today: Date { calendar.startOfDay(for: Date()) }
    private var days: Set<Date> {
        Set(history.filter { $0.success && !$0.friendResults.isEmpty && $0.friendResults.allSatisfy(\.success) }
            .map { calendar.startOfDay(for: $0.runTime) })
    }
    private var count: Int {
        let completed = days
        var index = completed.contains(today) ? 0 : 1
        let first = index
        while let day = calendar.date(byAdding: .day, value: -index, to: today), completed.contains(day) { index += 1 }
        return index - first
    }
    var body: some View {
        let completed = days
        let anchor = calendar.dateInterval(of: .weekOfYear, for: today)?.start ?? today
        VStack(alignment: .leading, spacing: 12) {
            Text("\(count) \(count == 1 ? "day" : "days") without a miss").font(.headline)
            LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 0), count: 7), spacing: 6) {
                ForEach(-21..<7, id: \.self) { index in
                    let day = calendar.date(byAdding: .day, value: index, to: anchor) ?? anchor
                    let done = completed.contains(day)
                    if index < -14 {
                        Text(day, format: .dateTime.weekday(.narrow)).foregroundStyle(.secondary)
                    } else {
                        Text(day, format: .dateTime.day())
                            .frame(maxWidth: .infinity, minHeight: 29)
                            .background(done ? Color.streak.opacity(0.18) : Color.clear, in: Capsule())
                            .overlay { if day == today { Capsule().stroke(Color.streak) } }
                            .opacity(day > today ? 0.45 : 1)
                    }
                }
            }.font(.subheadline.monospacedDigit())
        }.padding(.vertical, 6)
    }
}
