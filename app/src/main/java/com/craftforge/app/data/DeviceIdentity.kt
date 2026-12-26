package com.craftforge.app.data

/** Системна модель й опис постачальника можуть відрізнятися, особливо на GSI. */
internal data class DeviceIdentity(
    val name: String?,
    val model: String?,
    val maker: String?,
    val brand: String?,
    val vendorModel: String?,
    val firmwareChannel: String?,
    val vendorDevice: String?
) {
    companion object {
        private val brands = listOf(
            "Xiaomi", "Redmi", "POCO", "Google", "Motorola", "OnePlus", "OPPO", "realme",
            "Samsung", "HONOR", "HUAWEI", "vivo", "iQOO", "Nothing", "Sony", "ASUS", "Lenovo", "Nokia"
        ).associateBy { it.lowercase() }

        private fun normalize(value: String?) = value?.let { brands[it.lowercase()] ?: it }

        fun read(model: String?, maker: String?, brand: String?, prop: (String) -> String): DeviceIdentity {
            fun first(vararg keys: String) = keys.firstNotNullOfOrNull { HardwareFacts.valid(prop(it)) }
            val vendor = first("ro.product.vendor.model", "ro.product.odm.model")
            val code = HardwareFacts.valid(model) ?: vendor
            val manufacturer = normalize(HardwareFacts.valid(maker) ?: first("ro.product.vendor.manufacturer"))
            val label = normalize(HardwareFacts.valid(brand) ?: first("ro.product.vendor.brand", "ro.product.odm.brand"))
            val market = first(
                "ro.product.marketname", "ro.product.odm.marketname", "ro.product.vendor.marketname",
                "ro.product.product.marketname", "ro.config.marketing_name", "ro.vendor.oplus.market.name",
                "ro.oplus.market.name", "ro.oppo.market.name", "ro.vivo.market.name", "ro.mot.product.marketname"
            )
            val name = market ?: code?.let {
                val prefix = label ?: manufacturer
                val firstWord = it.substringBefore(' ').lowercase()
                when {
                    prefix == null || it.startsWith(prefix, ignoreCase = true) -> it
                    firstWord in brands || firstWord == "moto" -> it
                    else -> "$prefix $it"
                }
            }
            // Канал прошивки не визначає поточне місцезнаходження користувача.
            val channel = when (label ?: manufacturer) {
                "Motorola" -> first("ro.carrier", "ro.boot.carrier")
                "OnePlus", "OPPO", "realme" -> first("ro.vendor.oplus.regionmark", "ro.oplus.regionmark", "ro.oppo.regionmark")
                "Xiaomi", "Redmi", "POCO" -> first("ro.miui.build.region", "ro.boot.hwc")
                else -> null
            }
            return DeviceIdentity(
                name, code, manufacturer, label,
                vendorModel = vendor?.takeUnless { it.equals(code, true) },
                firmwareChannel = channel,
                vendorDevice = first("ro.product.vendor.device", "ro.product.odm.device")
            )
        }
    }
}
