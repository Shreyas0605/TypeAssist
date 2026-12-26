import UIKit

/// A settings-style list built from plain rows.
class FormController: UITableViewController {
    struct Row {
        let cell: UITableViewCell
        var action: (() -> Void)?
    }

    struct Section {
        var title: String?
        var footer: String?
        var rows: [Row]
    }

    private(set) var sections: [Section] = []

    init() { super.init(style: .insetGrouped) }
    required init?(coder: NSCoder) { fatalError("Not used") }

    override func viewDidLoad() {
        super.viewDidLoad()
        tableView.keyboardDismissMode = .interactive
    }

    override func viewWillAppear(_ animated: Bool) {
        super.viewWillAppear(animated)
        rebuild()
    }

    /// Subclasses return their content here.
    func build() -> [Section] { [] }

    func rebuild() {
        sections = build()
        tableView.reloadData()
    }

    // MARK: Rows

    func row(_ title: String, _ detail: String? = nil, image: String? = nil, tint: UIColor? = nil, value: String? = nil,
             check: Bool = false, enabled: Bool = true, action: (() -> Void)? = nil) -> Row {
        let cell = UITableViewCell(style: .default, reuseIdentifier: nil)
        var c = value == nil ? UIListContentConfiguration.subtitleCell() : UIListContentConfiguration.valueCell()
        c.text = title
        c.secondaryText = value ?? detail
        c.secondaryTextProperties.color = .secondaryLabel
        c.secondaryTextProperties.numberOfLines = 0
        c.textToSecondaryTextVerticalPadding = 3
        if let image = image {
            c.image = UIImage(systemName: image)
            c.imageProperties.tintColor = tint ?? Theme.brand
        }
        if !enabled { c.textProperties.color = .tertiaryLabel }
        cell.contentConfiguration = c
        cell.accessoryType = check ? .checkmark : .none
        cell.selectionStyle = action == nil ? .none : .default
        return Row(cell: cell, action: action)
    }

    func button(_ title: String, destructive: Bool = false, enabled: Bool = true, action: @escaping () -> Void) -> Row {
        let cell = UITableViewCell(style: .default, reuseIdentifier: nil)
        var c = UIListContentConfiguration.cell()
        c.text = title
        c.textProperties.color = !enabled ? .tertiaryLabel : destructive ? .systemRed : Theme.brand
        cell.contentConfiguration = c
        cell.accessibilityTraits = .button
        return Row(cell: cell, action: enabled ? action : nil)
    }

    func toggle(_ flag: Settings.Flag, _ detail: String? = nil) -> Row {
        var r = row(flag.title, detail)
        let s = UISwitch()
        s.onTintColor = Theme.brand
        s.isOn = Settings.shared[flag]
        s.addAction(UIAction { [weak s] _ in
            if let s = s { Settings.shared[flag] = s.isOn }
        }, for: .valueChanged)
        r.cell.accessoryView = s
        r.action = nil
        return r
    }

    /// A cell that hosts `view`, padded to match the other rows.
    func host(_ view: UIView, height: CGFloat) -> Row {
        let cell = UITableViewCell(style: .default, reuseIdentifier: nil)
        cell.selectionStyle = .none
        view.translatesAutoresizingMaskIntoConstraints = false
        cell.contentView.addSubview(view)
        let h = view.heightAnchor.constraint(equalToConstant: height)
        h.priority = UILayoutPriority(999)
        NSLayoutConstraint.activate([
            view.topAnchor.constraint(equalTo: cell.contentView.topAnchor, constant: 4),
            view.bottomAnchor.constraint(equalTo: cell.contentView.bottomAnchor, constant: -4),
            view.leadingAnchor.constraint(equalTo: cell.contentView.leadingAnchor, constant: 16),
            view.trailingAnchor.constraint(equalTo: cell.contentView.trailingAnchor, constant: -16),
            h
        ])
        return Row(cell: cell, action: nil)
    }

    // MARK: Table

    override func numberOfSections(in tableView: UITableView) -> Int { sections.count }
    override func tableView(_ tableView: UITableView, numberOfRowsInSection section: Int) -> Int { sections[section].rows.count }
    override func tableView(_ tableView: UITableView, cellForRowAt indexPath: IndexPath) -> UITableViewCell { sections[indexPath.section].rows[indexPath.row].cell }
    override func tableView(_ tableView: UITableView, titleForHeaderInSection section: Int) -> String? { sections[section].title }
    override func tableView(_ tableView: UITableView, titleForFooterInSection section: Int) -> String? { sections[section].footer }

    override func tableView(_ tableView: UITableView, didSelectRowAt indexPath: IndexPath) {
        tableView.deselectRow(at: indexPath, animated: true)
        sections[indexPath.section].rows[indexPath.row].action?()
    }
}
