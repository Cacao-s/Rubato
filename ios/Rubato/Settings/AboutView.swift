import RubatoKit
import RubatoRender
import SwiftUI

struct AboutView: View {
    private static let privacyPolicy = URL(string: "https://cacao-s.github.io/Rubato/privacy/")!

    @Environment(\.appTheme) private var theme
    @Environment(\.layout) private var layout
    @State private var items: [LicenseItem] = []
    @State private var reading: LicenseItem?
    let licenses: LicenseCatalog
    let version: String
    let onBack: () -> Void

    var body: some View {
        ZStack {
            if let reading {
                LicenseTextView(licenses: licenses, item: reading) { self.reading = nil }
            } else {
                main
            }
        }
        .onAppear { if items.isEmpty { items = licenses.list() } }
    }

    private var main: some View {
        VStack(alignment: .leading, spacing: layout.roomy ? 20 : 6) {
            PageHeader(tr(.about_title), id: "s17", onBack: onBack)
            FadingScroll {
                TwoColumns {
                    app
                } trailing: {
                    VStack(alignment: .leading, spacing: 8) {
                        GroupTitle(tr(.about_licenses))
                        PanelGroup {
                            ForEach(items) { item in
                                if item != items.first { Hairline() }
                                DisclosureRow(title: item.title, detail: item.source.isEmpty ? nil : item.source, detailLines: 1, id: "s17.license.\(item.fileName)") { reading = item }
                            }
                        }
                    }
                }
                .padding(.bottom, 12)
            }
        }
        .pagePadding()
        .padding(.bottom, -layout.pageBottom)
    }

    private var app: some View {
        VStack(alignment: .leading, spacing: 14) {
            VStack(alignment: .leading, spacing: 2) {
                Text(tr(.app_name)).themeType(.display).foregroundStyle(theme.tint)
                Text(tr(.app_tagline)).type(.heading, weight: .medium).foregroundStyle(theme.text)
            }
            Text(tr(.about_version, version)).type(.secondary).monospacedDigit().foregroundStyle(theme.secondaryText)
            Text(tr(.about_privacy)).type(.body).foregroundStyle(theme.text).fixedSize(horizontal: false, vertical: true)
            Link(destination: Self.privacyPolicy) {
                HStack(spacing: 6) {
                    Text(tr(.about_privacy_policy))
                    Image(systemName: "arrow.up.forward").imageScale(.small).accessibilityHidden(true)
                }
                .type(.body, weight: .medium)
                .foregroundStyle(theme.tint)
                .frame(minHeight: 44)
                .contentShape(Rectangle())
            }
            .accessibilityIdentifier("s17.privacy")
        }
    }
}

private struct LicenseTextView: View {
    @Environment(\.appTheme) private var theme
    @Environment(\.layout) private var layout
    @State private var lines: [String]?
    let licenses: LicenseCatalog
    let item: LicenseItem
    let onBack: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            PageHeader(item.title, id: "s17.text", onBack: onBack)
            if let lines {
                ScrollView {
                    LazyVStack(alignment: .leading, spacing: 0) {
                        ForEach(lines.indices, id: \.self) { index in
                            Text(lines[index].isEmpty ? " " : lines[index])
                                .font(.system(size: 13 * layout.scale, design: .monospaced))
                                .foregroundStyle(theme.text)
                        }
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(.bottom, 24)
                }
                .accessibilityIdentifier("s17.text")
            } else {
                Text(tr(.about_loading)).type(.body).foregroundStyle(theme.secondaryText)
                Spacer()
            }
        }
        .pagePadding()
        .padding(.bottom, -layout.pageBottom)
        .task {
            let fileName = item.fileName
            lines = await Task.detached { [licenses] in licenses.read(fileName) }.value
        }
    }
}
