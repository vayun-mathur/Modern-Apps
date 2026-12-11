import SwiftUI

// MARK: - User picture

struct UserPicture: View {
    let user: User
    let size: CGFloat

    var body: some View {
        ZStack {
            if let photo = user.photo,
               let data = photo.imageDataFromB64DataURI(),
               let ui = UIImage(data: data) {
                Image(uiImage: ui)
                    .resizable()
                    .scaledToFill()
            } else {
                Circle().fill(Color(.systemTeal))
                Text(String(user.name.first ?? "?"))
                    .font(.system(size: size * 0.45, weight: .bold))
                    .foregroundStyle(.white)
            }
        }
        .frame(width: size, height: size)
        .clipShape(Circle())
        .overlay(Circle().stroke(Color.accentColor, lineWidth: 2))
        .accessibilityHidden(true)
    }
}

private extension String {
    func imageDataFromB64DataURI() -> Data? {
        guard let range = self.range(of: ";base64,") else { return nil }
        let b64 = String(self[range.upperBound...])
        return Data(base64Encoded: b64)
    }
}

// MARK: - Battery bar

struct BatteryBar: View {
    let percent: Float
    let width: CGFloat = 30
    let height: CGFloat = 15

    private var clampedPercent: Float {
        percent.isFinite ? min(100, max(0, percent)) : 0
    }

    var fillColor: Color {
        if clampedPercent > 50 { return .green }
        if clampedPercent > 20 { return .yellow }
        return .red
    }

    var body: some View {
        HStack(spacing: 4) {
            ZStack(alignment: .leading) {
                RoundedRectangle(cornerRadius: 4)
                    .stroke(Color.accentColor, lineWidth: 2)
                    .frame(width: width, height: height)
                RoundedRectangle(cornerRadius: 3)
                    .fill(fillColor)
                    .frame(width: width * CGFloat(clampedPercent / 100), height: height)
            }
            Text(Strings.batteryPercentage(Int(clampedPercent)))
                .font(.caption2)
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel("Battery \(Int(clampedPercent)) percent")
    }
}

// MARK: - User card

struct UserCard: View {
    let user: User
    let latest: LocationValue?
    let showSupporting: Bool
    let onTap: () -> Void

    var lastUpdatedString: String {
        if let ts = latest?.timestamp { return TimeFormatting.timestring(ts, future: false) }
        return Strings.lastUpdatedNever
    }
    var sinceString: String {
        if user.locationName == "Unnamed Location" { return "" }
        let since = Date().timeIntervalSince(user.lastLocationChangeTime)
        if since < 60 { return Strings.sinceJustNow }
        if since < 900 { return Strings.sinceMinutesAgo(Int64(since) / 60) }
        let cal = Calendar.current
        let dayDiff = cal.dateComponents(
            [.day],
            from: cal.startOfDay(for: user.lastLocationChangeTime),
            to: cal.startOfDay(for: Date())
        ).day ?? 0
        let datePart: String
        switch dayDiff {
        case 0: datePart = Strings.today
        case 1: datePart = Strings.yesterday
        default: datePart = TimeFormatting.dayMonth.string(from: user.lastLocationChangeTime)
        }
        return Strings.sinceTimeDate(TimeFormatting.amPmTime.string(from: user.lastLocationChangeTime), datePart)
    }
    var speedString: String {
        TimeFormatting.formatSpeed(latest?.speed ?? 0)
    }

    private var cardContent: some View {
        HStack(alignment: .top, spacing: 12) {
            VStack(spacing: 4) {
                UserPicture(user: user, size: 56)
                if let b = latest?.battery {
                    BatteryBar(percent: b)
                }
            }
            VStack(alignment: .leading, spacing: 4) {
                Text(user.name).font(.headline).lineLimit(1)
                if showSupporting {
                    Text(Strings.userCardStatus(lastUpdatedString, user.locationName, sinceString))
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }
            }
            Spacer()
            if showSupporting {
                Text(speedString).font(.caption2).foregroundStyle(.secondary)
            }
        }
        .padding(12)
        .background(RoundedRectangle(cornerRadius: 12).fill(Color(.secondarySystemBackground)))
    }

    var body: some View {
        if showSupporting {
            Button(action: onTap) {
                cardContent
            }
            .buttonStyle(.plain)
            .accessibilityElement(children: .combine)
            .accessibilityHint("Shows details and location history")
        } else {
            cardContent
                .accessibilityElement(children: .combine)
        }
    }
}

// MARK: - Awaiting request card

struct AwaitingRequestCard: View {
    let id: Int64
    let onTap: () -> Void
    var body: some View {
        HStack {
            Text(Strings.requestFrom(Base26.encode(id)))
            Spacer()
            Button(action: onTap) {
                Image(systemName: "plus.circle.fill")
                    .font(.title2)
                    .frame(minWidth: 44, minHeight: 44)
                    .contentShape(Rectangle())
            }
            .accessibilityLabel("Review request from \(Base26.encode(id))")
        }
        .padding(12)
        .background(RoundedRectangle(cornerRadius: 12).fill(Color(.secondarySystemBackground)))
    }
}

// MARK: - Temporary link card

struct TemporaryLinkCard: View {
    let link: TemporaryLink
    var body: some View {
        HStack {
            VStack(alignment: .leading) {
                Text(link.name).font(.subheadline.bold())
                Text(Strings.expires(TimeFormatting.timestring(link.deleteAt, future: true)))
                    .font(.caption2)
                    .foregroundStyle(.secondary)
            }
            Spacer()
            Button {
                // The fragment carries the link's secret and never hits the server. New links
                // send just the 32-byte ML-KEM seed (`#s=`) with a Base26 id, which fits in an
                // SMS; links minted before that still carry their full private bundle.
                if let seed = link.pqcSeed {
                    Platform.copy("https://api.maproj.org/view/\(Base26.encode(link.id))#s=\(seed)", sensitive: true)
                } else if let pqcKey = link.pqcKey {
                    Platform.copy("https://api.maproj.org/view/\(UInt64(bitPattern: link.id))#pqc_key=\(pqcKey)", sensitive: true)
                }
            } label: {
                Image(systemName: "doc.on.doc")
                    .frame(minWidth: 44, minHeight: 44)
                    .contentShape(Rectangle())
            }
            .accessibilityLabel("Copy link for \(link.name)")
            Button(role: .destructive) {
                Database.shared.deleteTemporaryLink(link)
            } label: {
                Image(systemName: "trash")
                    .frame(minWidth: 44, minHeight: 44)
                    .contentShape(Rectangle())
            }
            .accessibilityLabel("Delete link \(link.name)")
        }
        .padding(12)
        .background(RoundedRectangle(cornerRadius: 12).fill(Color(.secondarySystemBackground)))
    }
}

// MARK: - Waypoint card

struct WaypointCard: View {
    let waypoint: Waypoint
    let users: [User]
    let onTap: () -> Void

    var here: [User] { users.filter { $0.locationName == waypoint.name } }
    var hereString: String {
        switch here.count {
        case 0: return Strings.nobodyHere
        case 1: return Strings.userIsHere(here[0].name)
        default: return Strings.usersAreHere(here.map { $0.name }.joined(separator: ", "))
        }
    }

    var body: some View {
        Button(action: onTap) {
            HStack {
                VStack(alignment: .leading) {
                    Text(waypoint.name).font(.subheadline.bold())
                    Text(hereString).font(.caption).foregroundStyle(.secondary)
                }
                Spacer()
                Image(systemName: "square.and.pencil")
                    .accessibilityHidden(true)
            }
            .padding(12)
            .background(RoundedRectangle(cornerRadius: 12).fill(Color(.secondarySystemBackground)))
        }
        .buttonStyle(.plain)
        .accessibilityElement(children: .combine)
        .accessibilityHint("Edits this saved place")
    }
}
