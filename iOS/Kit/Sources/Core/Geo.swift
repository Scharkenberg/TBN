import Foundation

struct Place: Sendable, Hashable, Codable {
    let lat: Double
    let lng: Double

    /// Great-circle distance in km.
    func km(to o: Place) -> Double {
        let rad = Double.pi / 180
        let a = pow(sin((o.lat - lat) * rad / 2), 2) + cos(lat * rad) * cos(o.lat * rad) * pow(sin((o.lng - lng) * rad / 2), 2)
        return 12_742 * asin(sqrt(a))
    }
}

/// Three significant figures in the device's number format: 0.43 km, 4.27 km, 42.7 km, 223 km.
func distanceLabel(_ km: Double) -> String {
    km.formatted(.number.precision(.fractionLength(km >= 100 ? 0 : km >= 10 ? 1 : 2))) + " km"
}
