import SwiftUI

@MainActor
@propertyWrapper
struct Kept<Value>: DynamicProperty {
    @Environment(AppModel.self) private var app
    private let key: String
    private let initial: Value

    init(wrappedValue: Value, _ key: String) {
        initial = wrappedValue
        self.key = key
    }

    var wrappedValue: Value {
        get { app.kept[key].flatMap { $0 as? Value } ?? initial }
        nonmutating set { app.kept[key] = newValue }
    }

    var projectedValue: Binding<Value> {
        Binding(get: { wrappedValue }, set: { wrappedValue = $0 })
    }
}
