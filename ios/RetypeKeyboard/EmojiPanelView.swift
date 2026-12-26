import UIKit

@MainActor
protocol EmojiPanelDelegate: AnyObject {
    func insertEmoji(_ e: String)
    func deletePressed(_ count: Int)
    func closeEmoji()
}

/// Emoji grid with one tab per category. The list comes from emoji.txt (Unicode data).
final class EmojiPanelView: UIView, UICollectionViewDataSource, UICollectionViewDelegateFlowLayout {
    weak var delegate: EmojiPanelDelegate?
    var theme = Theme.darkTheme { didSet { buildBar() } }
    private let grid: UICollectionView
    private let bar = UIStackView()
    private var category = 0
    private var shown: [String] = []
    private let icons = ["clock", "face.smiling", "hand.wave", "pawprint", "fork.knife", "car", "soccerball", "lightbulb", "number", "flag"]
    private lazy var groups: [[String]] = {
        guard let path = Bundle.main.path(forResource: "emoji", ofType: "txt"), let text = try? String(contentsOfFile: path, encoding: .utf8) else { return [] }
        return text.split(separator: "\n").map { $0.split(separator: " ").map(String.init) }
    }()

    override init(frame: CGRect) {
        let layout = UICollectionViewFlowLayout()
        layout.minimumInteritemSpacing = 0
        layout.minimumLineSpacing = 0
        grid = UICollectionView(frame: .zero, collectionViewLayout: layout)
        super.init(frame: frame)
        grid.backgroundColor = .clear
        grid.showsVerticalScrollIndicator = false
        grid.dataSource = self
        grid.delegate = self
        grid.register(EmojiCell.self, forCellWithReuseIdentifier: "e")
        bar.axis = .horizontal
        bar.distribution = .fillEqually
        addSubview(grid)
        addSubview(bar)
    }

    required init?(coder: NSCoder) { fatalError("Not used") }

    func open() { select(Settings.shared.recentEmoji.isEmpty ? 1 : 0) }

    private func select(_ c: Int) {
        category = c
        shown = c == 0 ? Settings.shared.recentEmoji : (c <= groups.count ? groups[c - 1] : [])
        grid.reloadData()
        grid.setContentOffset(.zero, animated: false)
        buildBar()
    }

    private func buildBar() {
        for v in bar.arrangedSubviews { v.removeFromSuperview() }
        func add(_ image: String?, _ title: String?, _ name: String, _ color: UIColor, _ action: @escaping () -> Void) {
            let b = UIButton(type: .system)
            if let image = image { b.setImage(UIImage(systemName: image), for: .normal) }
            b.setTitle(title, for: .normal)
            b.setTitleColor(color, for: .normal)
            b.tintColor = color
            b.accessibilityLabel = name
            b.addAction(UIAction { _ in action() }, for: .touchUpInside)
            bar.addArrangedSubview(b)
        }
        add(nil, "ABC", "Letters", theme.text) { [weak self] in self?.delegate?.closeEmoji() }
        for (i, icon) in icons.enumerated() {
            add(icon, nil, icon, i == category ? theme.accent : theme.dim) { [weak self] in self?.select(i) }
        }
        add("delete.left", nil, "Delete", theme.text) { [weak self] in self?.delegate?.deletePressed(0) }
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        grid.frame = CGRect(x: 4, y: 4, width: bounds.width - 8, height: bounds.height - 46)
        bar.frame = CGRect(x: 4, y: bounds.height - 42, width: bounds.width - 8, height: 42)
        grid.collectionViewLayout.invalidateLayout()
    }

    func collectionView(_ collectionView: UICollectionView, numberOfItemsInSection section: Int) -> Int { shown.count }

    func collectionView(_ collectionView: UICollectionView, cellForItemAt indexPath: IndexPath) -> UICollectionViewCell {
        let c = collectionView.dequeueReusableCell(withReuseIdentifier: "e", for: indexPath)
        (c as? EmojiCell)?.label.text = shown[indexPath.item]
        return c
    }

    func collectionView(_ collectionView: UICollectionView, layout collectionViewLayout: UICollectionViewLayout, sizeForItemAt indexPath: IndexPath) -> CGSize {
        let columns = max(8, (collectionView.bounds.width / 46).rounded(.down))
        return CGSize(width: (collectionView.bounds.width / columns).rounded(.down), height: 44)
    }

    func collectionView(_ collectionView: UICollectionView, didSelectItemAt indexPath: IndexPath) {
        let e = shown[indexPath.item]
        delegate?.insertEmoji(e)
        Settings.shared.recentEmoji = [e] + Settings.shared.recentEmoji.filter { $0 != e }
    }
}

private final class EmojiCell: UICollectionViewCell {
    let label = UILabel()

    override init(frame: CGRect) {
        super.init(frame: frame)
        label.font = .systemFont(ofSize: 30)
        label.textAlignment = .center
        label.frame = contentView.bounds
        label.autoresizingMask = [.flexibleWidth, .flexibleHeight]
        contentView.addSubview(label)
    }

    required init?(coder: NSCoder) { fatalError("Not used") }
}
