import SwiftUI

/// Vertical slider + ± buttons + date picker for browsing a user's historical locations.
struct HistoryBar: View {
    let userid: Int64
    @Binding var isShowingPresent: Bool
    @Binding var historicalPosition: Coord?

    @State private var pickedDate: Date = Date()
    @State private var pickedSecondsOfDay: Float = Float(Self.currentSecondsOfDay())
    @State private var showDatePicker = false

    static func currentSecondsOfDay() -> Int {
        let comps = Calendar.current.dateComponents([.hour, .minute, .second], from: Date())
        return (comps.hour ?? 0) * 3600 + (comps.minute ?? 0) * 60 + (comps.second ?? 0)
    }

    private var simulatedTimestamp: Date {
        let startOfDay = Calendar.current.startOfDay(for: pickedDate)
        return startOfDay.addingTimeInterval(TimeInterval(pickedSecondsOfDay))
    }

    private var maxSeconds: Float {
        let today = Calendar.current.isDateInToday(pickedDate)
        return today ? Float(Self.currentSecondsOfDay()) : 86399.9
    }

    private func bump(_ delta: Float) {
        let v = min(maxSeconds, max(0, pickedSecondsOfDay + delta))
        pickedSecondsOfDay = v
    }

    private func updateHistoricalPosition() {
        let locs = Database.shared.locationsFor(userid: userid)
        guard !locs.isEmpty else { return }
        let target = simulatedTimestamp
        let closest = locs.min { abs($0.timestamp.timeIntervalSince(target)) < abs($1.timestamp.timeIntervalSince(target)) }
        historicalPosition = closest?.coord
    }

    var body: some View {
        VStack(spacing: 4) {
            if !isShowingPresent {
                // Vertical slider (rotated horizontal slider).
                GeometryReader { geo in
                    Slider(value: $pickedSecondsOfDay, in: 0...max(1, maxSeconds))
                        .rotationEffect(.degrees(-90))
                        .frame(width: geo.size.height, height: geo.size.width)
                        .position(x: geo.size.width / 2, y: geo.size.height / 2)
                        .onChange(of: pickedSecondsOfDay) { _, _ in updateHistoricalPosition() }
                        .accessibilityLabel("Time of day")
                        .accessibilityValue(TimeFormatting.amPmTimeSeconds.string(from: simulatedTimestamp))
                }
                .frame(maxHeight: .infinity)

                HStack {
                    Button { bump(-5 * 60) } label: {
                        Text(Strings.historyRewindLarge)
                            .frame(minWidth: 44, minHeight: 32)
                            .contentShape(Rectangle())
                    }
                    .accessibilityLabel("Back 5 minutes")
                    Spacer()
                    Button { bump(5 * 60) } label: {
                        Text(Strings.historyForwardLarge)
                            .frame(minWidth: 44, minHeight: 32)
                            .contentShape(Rectangle())
                    }
                    .accessibilityLabel("Forward 5 minutes")
                }
                HStack {
                    Button { bump(-60) } label: {
                        Text(Strings.historyRewindMedium)
                            .frame(minWidth: 44, minHeight: 32)
                            .contentShape(Rectangle())
                    }
                    .accessibilityLabel("Back 1 minute")
                    Spacer()
                    Button { bump(60) } label: {
                        Text(Strings.historyForwardMedium)
                            .frame(minWidth: 44, minHeight: 32)
                            .contentShape(Rectangle())
                    }
                    .accessibilityLabel("Forward 1 minute")
                }
                HStack {
                    Button { bump(-10) } label: {
                        Text(Strings.historyRewindSmall)
                            .frame(minWidth: 44, minHeight: 32)
                            .contentShape(Rectangle())
                    }
                    .accessibilityLabel("Back 10 seconds")
                    Spacer()
                    Button { bump(10) } label: {
                        Text(Strings.historyForwardSmall)
                            .frame(minWidth: 44, minHeight: 32)
                            .contentShape(Rectangle())
                    }
                    .accessibilityLabel("Forward 10 seconds")
                }
                .font(.caption)

                Text(TimeFormatting.amPmTimeSeconds.string(from: simulatedTimestamp))
                    .font(.caption2)

                Button {
                    showDatePicker = true
                } label: {
                    Text(TimeFormatting.dayMonth.string(from: pickedDate))
                        .frame(maxWidth: .infinity, minHeight: 44)
                        .contentShape(Rectangle())
                }
                .font(.caption2)
                .accessibilityLabel("Date \(TimeFormatting.dayMonth.string(from: pickedDate))")
                .accessibilityHint("Opens calendar to choose a date")
            }

            Button {
                isShowingPresent.toggle()
                if !isShowingPresent {
                    pickedDate = Date()
                    pickedSecondsOfDay = Float(Self.currentSecondsOfDay())
                    updateHistoricalPosition()
                } else {
                    historicalPosition = nil
                }
            } label: {
                Text(isShowingPresent ? Strings.historyButton : Strings.hideButton)
                    .frame(maxWidth: .infinity, minHeight: 44)
                    .contentShape(Rectangle())
            }
            .font(.caption2)
        }
        .padding(6)
        .background(RoundedRectangle(cornerRadius: 10).fill(.ultraThinMaterial))
        .sheet(isPresented: $showDatePicker) {
            VStack {
                DatePicker(
                    "Pick Date",
                    selection: $pickedDate,
                    in: ...Date(),
                    displayedComponents: .date
                )
                .datePickerStyle(.graphical)
                Button(Strings.okButton) {
                    showDatePicker = false
                    pickedSecondsOfDay = min(maxSeconds, max(0, pickedSecondsOfDay))
                    updateHistoricalPosition()
                }
                .buttonStyle(.borderedProminent)
                .padding()
            }
            .padding()
        }
    }
}
