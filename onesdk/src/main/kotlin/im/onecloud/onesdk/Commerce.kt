package im.onecloud.onesdk

/**
 * 커머스 상품 — `trackProductViewed` · `trackCartItemAdded` 와 주문 items 에 쓴다.
 * 속성 이름은 표준(`productId name price quantity currency category url image`).
 */
public class Product @JvmOverloads constructor(
    public val productId: String,
    public val name: String? = null,
    public val price: Double? = null,
    public val quantity: Int? = null,
    /** ISO 4217(예: KRW) */
    public val currency: String? = null,
    public val category: String? = null,
    public val url: String? = null,
    public val image: String? = null,
    /** 그 밖의 속성 */
    public val properties: Map<String, Any?> = emptyMap(),
) {
    internal fun toProps(): Map<String, Any?> {
        val m = LinkedHashMap<String, Any?>()
        m.putAll(properties)
        m["productId"] = productId
        name?.let { m["name"] = it }
        price?.let { m["price"] = it }
        quantity?.let { m["quantity"] = it }
        currency?.let { m["currency"] = it }
        category?.let { m["category"] = it }
        url?.let { m["url"] = it }
        image?.let { m["image"] = it }
        return m
    }

    override fun toString(): String = "Product(productId=$productId, name=$name, price=$price, quantity=$quantity)"

    public companion object {
        /** 래퍼 SDK 용: 표준 키 + 나머지는 properties */
        @JvmStatic
        public fun fromMap(map: Map<String, Any?>): Product {
            val extra = LinkedHashMap(map)
            val keys = listOf("productId", "name", "price", "quantity", "currency", "category", "url", "image", "properties")
            keys.forEach { extra.remove(it) }
            @Suppress("UNCHECKED_CAST")
            (map["properties"] as? Map<String, Any?>)?.let { extra.putAll(it) }
            return Product(
                productId = map["productId"]?.toString() ?: "",
                name = map["name"] as? String,
                price = (map["price"] as? Number)?.toDouble(),
                quantity = (map["quantity"] as? Number)?.toInt(),
                currency = map["currency"] as? String,
                category = map["category"] as? String,
                url = map["url"] as? String,
                image = map["image"] as? String,
                properties = extra,
            )
        }
    }
}

/** 주문 — `trackCheckoutStarted` · `trackOrderCompleted`. 속성 `orderId revenue currency items[]` */
public class Order @JvmOverloads constructor(
    public val orderId: String?,
    /** 주문 금액(통화 단위 그대로, 예: 원) */
    public val revenue: Double,
    public val currency: String,
    public val items: List<Product> = emptyList(),
    public val properties: Map<String, Any?> = emptyMap(),
) {
    internal fun toProps(): Map<String, Any?> {
        val m = LinkedHashMap<String, Any?>()
        m.putAll(properties)
        orderId?.let { m["orderId"] = it }
        m["revenue"] = revenue
        m["currency"] = currency
        m["items"] = items.map { it.toProps() }
        return m
    }

    override fun toString(): String = "Order(orderId=$orderId, revenue=$revenue, currency=$currency, items=${items.size})"

    public companion object {
        /** 래퍼 SDK 용 */
        @JvmStatic
        public fun fromMap(map: Map<String, Any?>): Order {
            val extra = LinkedHashMap(map)
            listOf("orderId", "revenue", "currency", "items", "properties").forEach { extra.remove(it) }
            @Suppress("UNCHECKED_CAST")
            (map["properties"] as? Map<String, Any?>)?.let { extra.putAll(it) }
            @Suppress("UNCHECKED_CAST")
            val items = (map["items"] as? List<Any?>).orEmpty().mapNotNull { (it as? Map<String, Any?>)?.let(Product::fromMap) }
            return Order(
                orderId = map["orderId"]?.toString(),
                revenue = (map["revenue"] as? Number)?.toDouble() ?: 0.0,
                currency = map["currency"] as? String ?: "",
                items = items,
                properties = extra,
            )
        }
    }
}

/** 표준 커머스 이벤트 이름(architecture.md 13절) */
public object CommerceEvents {
    public const val PRODUCT_VIEWED: String = "product_viewed"
    public const val CART_ITEM_ADDED: String = "cart_item_added"
    public const val CHECKOUT_STARTED: String = "checkout_started"
    public const val ORDER_COMPLETED: String = "order_completed"
}
