package com.warehouse.rag.config

import com.zaxxer.hikari.HikariConfig
import com.zaxxer.hikari.HikariDataSource
import java.sql.Connection
import javax.sql.DataSource

/** Tạo và tái sử dụng Hikari connection pool để repository dùng chung kết nối MySQL. */
object DatabaseFactory {
    private var dataSource: HikariDataSource? = null

    fun init(): DataSource {
        dataSource?.let { return it }

        val rawUrl = AppConfig.mysqlUrl.trim()
        // Chuẩn hóa charset để driver MySQL xử lý đúng nội dung tiếng Việt.
        val sanitizedUrl = rawUrl
            .replace("characterEncoding=utf8mb4", "characterEncoding=UTF-8", ignoreCase = true)
            .replace("characterEncoding=utf8", "characterEncoding=UTF-8", ignoreCase = true)

        val jdbcUrl = if (sanitizedUrl.contains("?")) {
            if (sanitizedUrl.contains("characterEncoding=", ignoreCase = true)) {
                sanitizedUrl
            } else {
                "$sanitizedUrl&useUnicode=true&characterEncoding=UTF-8&serverTimezone=UTC"
            }
        } else {
            "$sanitizedUrl?useUnicode=true&characterEncoding=UTF-8&serverTimezone=UTC"
        }

        val config = HikariConfig().apply {
            poolName = "WarehouseRagHikariPool"
            this.jdbcUrl = jdbcUrl
            username = AppConfig.mysqlUser
            password = AppConfig.mysqlPassword
            driverClassName = "com.mysql.cj.jdbc.Driver"
            maximumPoolSize = 10
            minimumIdle = 2
            connectionTimeout = 30_000
            idleTimeout = 600_000
            maxLifetime = 1_800_000
            addDataSourceProperty("cachePrepStmts", "true")
            addDataSourceProperty("prepStmtCacheSize", "250")
            addDataSourceProperty("prepStmtCacheSqlLimit", "2048")
        }

        val ds = HikariDataSource(config)
        dataSource = ds
        return ds
    }

    /** Trả về kết nối từ pool, chỉ khởi tạo pool khi chưa có. */
    fun getConnection(): Connection {
        return (dataSource ?: init()).connection
    }
}
