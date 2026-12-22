package com.example.data.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.example.data.dao.BackupDao
import com.example.data.dao.BeneficiaryDao
import com.example.data.dao.ItemCategoryDao
import com.example.data.dao.ItemDao
import com.example.data.dao.ItemStatusDao
import com.example.data.dao.ItemUnitDao
import com.example.data.dao.ItemUnitSerialDao
import com.example.data.dao.SerialSubUnitDao
import com.example.data.dao.OperationAuditLogDao
import com.example.data.dao.PersonnelRecordDao
import com.example.data.dao.PersonnelLookupOptionDao
import com.example.data.dao.SmallerUnitDao
import com.example.data.dao.StockAdjustmentDao
import com.example.data.dao.SupplierDao
import com.example.data.dao.VoucherDao
import com.example.data.dao.WarehouseDao
import com.example.data.dao.WarehouseItemAssociationDao
import com.example.data.dao.WarehousePartyDao
import com.example.data.model.BackupRecord
import com.example.data.model.Beneficiary
import com.example.data.model.Item
import com.example.data.model.ItemCategory
import com.example.data.model.ItemStatus
import com.example.data.model.ItemUnit
import com.example.data.model.ItemUnitSerialRecord
import com.example.data.model.SerialSubUnit
import com.example.data.model.OperationAuditLog
import com.example.data.model.PersonnelRecord
import com.example.data.model.PersonnelLookupOption
import com.example.data.model.SmallerUnit
import com.example.data.model.StockAdjustmentLog
import com.example.data.model.Supplier
import com.example.data.model.Voucher
import com.example.data.model.VoucherItem
import com.example.data.model.VoucherType
import com.example.data.model.Warehouse
import com.example.data.model.WarehouseItemAssociation
import com.example.data.model.WarehouseParty

class DatabaseConverters {
    @TypeConverter
    fun fromVoucherType(type: VoucherType?): String? = type?.name

    @TypeConverter
    fun toVoucherType(value: String?): VoucherType? {
        return value?.let {
            try {
                VoucherType.valueOf(it)
            } catch (e: Exception) {
                VoucherType.INWARD
            }
        }
    }
}

@Database(
    entities = [
        Warehouse::class,
        Item::class,
        Beneficiary::class,
        Voucher::class,
        VoucherItem::class,
        BackupRecord::class,
        Supplier::class,
        WarehouseParty::class,
        ItemCategory::class,
        ItemUnit::class,
        SmallerUnit::class,
        ItemStatus::class,
        StockAdjustmentLog::class,
        WarehouseItemAssociation::class,
        ItemUnitSerialRecord::class,
        SerialSubUnit::class,
        OperationAuditLog::class,
        PersonnelRecord::class,
        PersonnelLookupOption::class
    ],
    version = 25,
    exportSchema = false
)
@TypeConverters(DatabaseConverters::class)
abstract class AppDatabase : RoomDatabase() {
    abstract fun warehouseDao(): WarehouseDao
    abstract fun itemDao(): ItemDao
    abstract fun beneficiaryDao(): BeneficiaryDao
    abstract fun voucherDao(): VoucherDao
    abstract fun backupDao(): BackupDao
    abstract fun supplierDao(): SupplierDao
    abstract fun warehousePartyDao(): WarehousePartyDao
    abstract fun itemCategoryDao(): ItemCategoryDao
    abstract fun itemUnitDao(): ItemUnitDao
    abstract fun smallerUnitDao(): SmallerUnitDao
    abstract fun itemStatusDao(): ItemStatusDao
    abstract fun stockAdjustmentDao(): StockAdjustmentDao
    abstract fun warehouseItemAssociationDao(): WarehouseItemAssociationDao
    abstract fun itemUnitSerialDao(): ItemUnitSerialDao
    abstract fun serialSubUnitDao(): SerialSubUnitDao
    abstract fun operationAuditLogDao(): OperationAuditLogDao
    abstract fun personnelRecordDao(): PersonnelRecordDao
    abstract fun personnelLookupOptionDao(): PersonnelLookupOptionDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        private fun hasColumn(db: SupportSQLiteDatabase, table: String, column: String): Boolean {
            db.query("PRAGMA table_info(`$table`)").use { cursor ->
                val nameIdx = cursor.getColumnIndex("name")
                while (cursor.moveToNext()) {
                    if (nameIdx >= 0 && cursor.getString(nameIdx) == column) {
                        return true
                    }
                }
            }
            return false
        }

        private fun ensureUpgradeTablesAndColumns(db: SupportSQLiteDatabase) {
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `suppliers` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, `phone` TEXT NOT NULL, `address` TEXT NOT NULL, `notes` TEXT NOT NULL, `createdAt` INTEGER NOT NULL)"
            )
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `warehouse_parties` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, `role` TEXT NOT NULL, `phone` TEXT NOT NULL, `notes` TEXT NOT NULL, `createdAt` INTEGER NOT NULL)"
            )
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `item_categories` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, `notes` TEXT NOT NULL)"
            )
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `item_units` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, `smallerUnit` TEXT NOT NULL DEFAULT 'حبة', `smallerUnitsCount` REAL NOT NULL DEFAULT 1.0, `smallerUnitCapacity` REAL NOT NULL DEFAULT 1.0, `hasMediumUnit` INTEGER NOT NULL DEFAULT 0, `mediumUnit` TEXT NOT NULL DEFAULT '', `mediumUnitsCount` REAL NOT NULL DEFAULT 0.0, `smallUnitsPerMedium` REAL NOT NULL DEFAULT 1.0)"
            )
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `warehouse_items` (`warehouseId` INTEGER NOT NULL, `itemId` INTEGER NOT NULL, `customMinStock` REAL, `isRemoved` INTEGER NOT NULL DEFAULT 0, PRIMARY KEY(`warehouseId`, `itemId`))"
            )
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `stock_adjustments` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `warehouseId` INTEGER NOT NULL, `itemId` INTEGER NOT NULL, `oldQuantity` REAL NOT NULL, `newQuantity` REAL NOT NULL, `reasonNote` TEXT NOT NULL, `adjustedAt` INTEGER NOT NULL)"
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_stock_adjustments_warehouseId` ON `stock_adjustments` (`warehouseId`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_stock_adjustments_itemId` ON `stock_adjustments` (`itemId`)")

            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `item_unit_serials` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `warehouseId` INTEGER NOT NULL, `itemId` INTEGER NOT NULL, `unitIndex` INTEGER NOT NULL, `serialNumber` TEXT NOT NULL, `status` TEXT NOT NULL, `notes` TEXT NOT NULL, `disbursedVoucherId` INTEGER, `updatedAt` INTEGER NOT NULL)"
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_item_unit_serials_warehouseId_itemId` ON `item_unit_serials` (`warehouseId`, `itemId`)")
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `serial_sub_units` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL)"
            )
            if (!hasColumn(db, "item_unit_serials", "subUnit")) {
                db.execSQL("ALTER TABLE `item_unit_serials` ADD COLUMN `subUnit` TEXT NOT NULL DEFAULT ''")
            }

            if (!hasColumn(db, "items", "attachmentUri")) {
                db.execSQL("ALTER TABLE `items` ADD COLUMN `attachmentUri` TEXT")
            }
            if (!hasColumn(db, "items", "attachmentType")) {
                db.execSQL("ALTER TABLE `items` ADD COLUMN `attachmentType` TEXT")
            }
            if (!hasColumn(db, "item_units", "smallerUnit")) {
                db.execSQL("ALTER TABLE `item_units` ADD COLUMN `smallerUnit` TEXT NOT NULL DEFAULT 'حبة'")
            }
            if (!hasColumn(db, "item_units", "smallerUnitsCount")) {
                db.execSQL("ALTER TABLE `item_units` ADD COLUMN `smallerUnitsCount` REAL NOT NULL DEFAULT 1.0")
            }
            if (!hasColumn(db, "item_units", "smallerUnitCapacity")) {
                db.execSQL("ALTER TABLE `item_units` ADD COLUMN `smallerUnitCapacity` REAL NOT NULL DEFAULT 1.0")
            }
            if (!hasColumn(db, "item_units", "hasMediumUnit")) {
                db.execSQL("ALTER TABLE `item_units` ADD COLUMN `hasMediumUnit` INTEGER NOT NULL DEFAULT 0")
            }
            if (!hasColumn(db, "item_units", "mediumUnit")) {
                db.execSQL("ALTER TABLE `item_units` ADD COLUMN `mediumUnit` TEXT NOT NULL DEFAULT ''")
            }
            if (!hasColumn(db, "item_units", "mediumUnitsCount")) {
                db.execSQL("ALTER TABLE `item_units` ADD COLUMN `mediumUnitsCount` REAL NOT NULL DEFAULT 0.0")
            }
            if (!hasColumn(db, "item_units", "smallUnitsPerMedium")) {
                db.execSQL("ALTER TABLE `item_units` ADD COLUMN `smallUnitsPerMedium` REAL NOT NULL DEFAULT 1.0")
            }
            if (!hasColumn(db, "voucher_items", "serialNumber")) {
                db.execSQL("ALTER TABLE `voucher_items` ADD COLUMN `serialNumber` TEXT NOT NULL DEFAULT ''")
            }
            if (!hasColumn(db, "voucher_items", "itemStatus")) {
                db.execSQL("ALTER TABLE `voucher_items` ADD COLUMN `itemStatus` TEXT NOT NULL DEFAULT ''")
            }
            if (!hasColumn(db, "voucher_items", "itemReceiverName")) {
                db.execSQL("ALTER TABLE `voucher_items` ADD COLUMN `itemReceiverName` TEXT NOT NULL DEFAULT ''")
            }
            if (!hasColumn(db, "voucher_items", "attachmentUri")) {
                db.execSQL("ALTER TABLE `voucher_items` ADD COLUMN `attachmentUri` TEXT")
            }
            if (!hasColumn(db, "voucher_items", "attachmentType")) {
                db.execSQL("ALTER TABLE `voucher_items` ADD COLUMN `attachmentType` TEXT")
            }
            if (!hasColumn(db, "voucher_items", "sourceSerialRecordId")) {
                db.execSQL("ALTER TABLE `voucher_items` ADD COLUMN `sourceSerialRecordId` INTEGER")
            }
            if (!hasColumn(db, "voucher_items", "sourceUnitIndex")) {
                db.execSQL("ALTER TABLE `voucher_items` ADD COLUMN `sourceUnitIndex` INTEGER")
            }
            if (!hasColumn(db, "voucher_items", "mediumUnit")) {
                db.execSQL("ALTER TABLE `voucher_items` ADD COLUMN `mediumUnit` TEXT NOT NULL DEFAULT ''")
            }
            if (!hasColumn(db, "voucher_items", "mediumQuantity")) {
                db.execSQL("ALTER TABLE `voucher_items` ADD COLUMN `mediumQuantity` REAL NOT NULL DEFAULT 0.0")
            }
            if (!hasColumn(db, "voucher_items", "mediumUnitsPerLarge")) {
                db.execSQL("ALTER TABLE `voucher_items` ADD COLUMN `mediumUnitsPerLarge` REAL NOT NULL DEFAULT 0.0")
            }
            if (!hasColumn(db, "voucher_items", "smallUnitsPerMedium")) {
                db.execSQL("ALTER TABLE `voucher_items` ADD COLUMN `smallUnitsPerMedium` REAL NOT NULL DEFAULT 1.0")
            }
            if (!hasColumn(db, "item_unit_serials", "disbursedVoucherId")) {
                db.execSQL("ALTER TABLE `item_unit_serials` ADD COLUMN `disbursedVoucherId` INTEGER")
            }
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `smaller_units` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, `capacity` REAL NOT NULL DEFAULT 1.0, `parentUnitId` INTEGER NOT NULL DEFAULT 0, `parentUnitName` TEXT NOT NULL DEFAULT '', `unitLevel` TEXT NOT NULL DEFAULT 'SMALL', `countInParent` REAL NOT NULL DEFAULT 1.0, `mediumUnitName` TEXT NOT NULL DEFAULT '')"
            )
            if (!hasColumn(db, "smaller_units", "parentUnitId")) {
                db.execSQL("ALTER TABLE `smaller_units` ADD COLUMN `parentUnitId` INTEGER NOT NULL DEFAULT 0")
            }
            if (!hasColumn(db, "smaller_units", "parentUnitName")) {
                db.execSQL("ALTER TABLE `smaller_units` ADD COLUMN `parentUnitName` TEXT NOT NULL DEFAULT ''")
            }
            if (!hasColumn(db, "smaller_units", "unitLevel")) {
                db.execSQL("ALTER TABLE `smaller_units` ADD COLUMN `unitLevel` TEXT NOT NULL DEFAULT 'SMALL'")
            }
            if (!hasColumn(db, "smaller_units", "countInParent")) {
                db.execSQL("ALTER TABLE `smaller_units` ADD COLUMN `countInParent` REAL NOT NULL DEFAULT 1.0")
            }
            if (!hasColumn(db, "smaller_units", "mediumUnitName")) {
                db.execSQL("ALTER TABLE `smaller_units` ADD COLUMN `mediumUnitName` TEXT NOT NULL DEFAULT ''")
            }
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `item_statuses` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL)"
            )
            if (!hasColumn(db, "items", "smallerUnitCapacity")) {
                db.execSQL("ALTER TABLE `items` ADD COLUMN `smallerUnitCapacity` REAL NOT NULL DEFAULT 1.0")
            }
            if (!hasColumn(db, "items", "hasSerialNumbers")) {
                db.execSQL("ALTER TABLE `items` ADD COLUMN `hasSerialNumbers` INTEGER NOT NULL DEFAULT 0")
            }
            if (!hasColumn(db, "items", "hasMediumUnit")) {
                db.execSQL("ALTER TABLE `items` ADD COLUMN `hasMediumUnit` INTEGER NOT NULL DEFAULT 0")
            }
            if (!hasColumn(db, "items", "mediumUnit")) {
                db.execSQL("ALTER TABLE `items` ADD COLUMN `mediumUnit` TEXT NOT NULL DEFAULT ''")
            }
            if (!hasColumn(db, "items", "mediumUnitsPerLarge")) {
                db.execSQL("ALTER TABLE `items` ADD COLUMN `mediumUnitsPerLarge` REAL NOT NULL DEFAULT 0.0")
            }
            if (!hasColumn(db, "items", "smallUnitsPerMedium")) {
                db.execSQL("ALTER TABLE `items` ADD COLUMN `smallUnitsPerMedium` REAL NOT NULL DEFAULT 1.0")
            }
        }

        val MIGRATION_1_8 = object : Migration(1, 8) {
            override fun migrate(db: SupportSQLiteDatabase) = ensureUpgradeTablesAndColumns(db)
        }
        val MIGRATION_2_8 = object : Migration(2, 8) {
            override fun migrate(db: SupportSQLiteDatabase) = ensureUpgradeTablesAndColumns(db)
        }
        val MIGRATION_3_8 = object : Migration(3, 8) {
            override fun migrate(db: SupportSQLiteDatabase) = ensureUpgradeTablesAndColumns(db)
        }
        val MIGRATION_4_8 = object : Migration(4, 8) {
            override fun migrate(db: SupportSQLiteDatabase) = ensureUpgradeTablesAndColumns(db)
        }
        val MIGRATION_5_8 = object : Migration(5, 8) {
            override fun migrate(db: SupportSQLiteDatabase) = ensureUpgradeTablesAndColumns(db)
        }
        val MIGRATION_6_8 = object : Migration(6, 8) {
            override fun migrate(db: SupportSQLiteDatabase) = ensureUpgradeTablesAndColumns(db)
        }
        val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) = ensureUpgradeTablesAndColumns(db)
        }

        val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS `operation_audit_logs` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `timestamp` INTEGER NOT NULL, `actorName` TEXT NOT NULL, `deviceName` TEXT NOT NULL, `operationType` TEXT NOT NULL, `title` TEXT NOT NULL, `details` TEXT NOT NULL)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_operation_audit_logs_timestamp` ON `operation_audit_logs` (`timestamp`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_operation_audit_logs_actorName` ON `operation_audit_logs` (`actorName`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_operation_audit_logs_operationType` ON `operation_audit_logs` (`operationType`)")
            }
        }

        val MIGRATION_9_10 = object : Migration(9, 10) {
            override fun migrate(db: SupportSQLiteDatabase) {
                if (!hasColumn(db, "vouchers", "createdBy")) {
                    db.execSQL("ALTER TABLE `vouchers` ADD COLUMN `createdBy` TEXT NOT NULL DEFAULT ''")
                }
                if (!hasColumn(db, "vouchers", "deviceName")) {
                    db.execSQL("ALTER TABLE `vouchers` ADD COLUMN `deviceName` TEXT NOT NULL DEFAULT 'الجهاز الرئيسي'")
                }
                if (!hasColumn(db, "vouchers", "numberingWarehouseId")) {
                    db.execSQL("ALTER TABLE `vouchers` ADD COLUMN `numberingWarehouseId` INTEGER")
                }
                // Continue existing numbering after migration, per warehouse.
                db.execSQL("UPDATE `vouchers` SET `numberingWarehouseId` = CASE WHEN `voucherType` = 'INWARD' THEN `destinationWarehouseId` ELSE `sourceWarehouseId` END WHERE `numberingWarehouseId` IS NULL")
            }
        }

        val MIGRATION_10_11 = object : Migration(10, 11) {
            override fun migrate(db: SupportSQLiteDatabase) {
                ensureUpgradeTablesAndColumns(db)
            }
        }

        val MIGRATION_11_12 = object : Migration(11, 12) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // Preserve IDs so the owner can publish permanent cloud tombstones.
                // This prevents old shared catalog rows from being downloaded again.
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `pending_lookup_deletions` " +
                        "(`entityType` TEXT NOT NULL, `localId` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`entityType`, `localId`))"
                )
                db.execSQL(
                    "INSERT OR IGNORE INTO `pending_lookup_deletions` (`entityType`, `localId`) " +
                        "SELECT 'category', `id` FROM `item_categories`"
                )
                db.execSQL(
                    "INSERT OR IGNORE INTO `pending_lookup_deletions` (`entityType`, `localId`) " +
                        "SELECT 'unit', `id` FROM `item_units`"
                )
                db.execSQL(
                    "INSERT OR IGNORE INTO `pending_lookup_deletions` (`entityType`, `localId`) " +
                        "SELECT 'smaller_unit', `id` FROM `smaller_units`"
                )
                // Keep all stock, item, warehouse, voucher, and audit tables unchanged.
                db.execSQL("DELETE FROM `item_categories`")
                db.execSQL("DELETE FROM `item_units`")
                db.execSQL("DELETE FROM `smaller_units`")
            }
        }

        val MIGRATION_12_13 = object : Migration(12, 13) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // Also clean installs that already reached database v12 before the
                // permanent catalog-deletion fix was installed.
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `pending_lookup_deletions` " +
                        "(`entityType` TEXT NOT NULL, `localId` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`entityType`, `localId`))"
                )
                db.execSQL(
                    "INSERT OR IGNORE INTO `pending_lookup_deletions` (`entityType`, `localId`) " +
                        "SELECT 'category', `id` FROM `item_categories`"
                )
                db.execSQL(
                    "INSERT OR IGNORE INTO `pending_lookup_deletions` (`entityType`, `localId`) " +
                        "SELECT 'unit', `id` FROM `item_units`"
                )
                db.execSQL(
                    "INSERT OR IGNORE INTO `pending_lookup_deletions` (`entityType`, `localId`) " +
                        "SELECT 'smaller_unit', `id` FROM `smaller_units`"
                )
                db.execSQL("DELETE FROM `item_categories`")
                db.execSQL("DELETE FROM `item_units`")
                db.execSQL("DELETE FROM `smaller_units`")
            }
        }

        val MIGRATION_13_14 = object : Migration(13, 14) {
            override fun migrate(db: SupportSQLiteDatabase) {
                if (!hasColumn(db, "items", "fuelType")) {
                    db.execSQL("ALTER TABLE `items` ADD COLUMN `fuelType` TEXT NOT NULL DEFAULT ''")
                }
                if (!hasColumn(db, "items", "fuelTankCapacity")) {
                    db.execSQL("ALTER TABLE `items` ADD COLUMN `fuelTankCapacity` REAL NOT NULL DEFAULT 0.0")
                }
            }
        }

        val MIGRATION_14_15 = object : Migration(14, 15) {
            override fun migrate(db: SupportSQLiteDatabase) {
                if (!hasColumn(db, "item_unit_serials", "statusDate")) {
                    db.execSQL("ALTER TABLE `item_unit_serials` ADD COLUMN `statusDate` TEXT NOT NULL DEFAULT ''")
                }
                if (!hasColumn(db, "item_unit_serials", "fuelTypeOverride")) {
                    db.execSQL("ALTER TABLE `item_unit_serials` ADD COLUMN `fuelTypeOverride` TEXT NOT NULL DEFAULT ''")
                }
                if (!hasColumn(db, "item_unit_serials", "fuelTankCapacityOverride")) {
                    db.execSQL("ALTER TABLE `item_unit_serials` ADD COLUMN `fuelTankCapacityOverride` REAL")
                }
            }
        }

        val MIGRATION_15_16 = object : Migration(15, 16) {
            override fun migrate(db: SupportSQLiteDatabase) {
                if (!hasColumn(db, "voucher_items", "serialSubUnit")) {
                    db.execSQL("ALTER TABLE `voucher_items` ADD COLUMN `serialSubUnit` TEXT NOT NULL DEFAULT ''")
                }
                if (!hasColumn(db, "voucher_items", "serialStatusDate")) {
                    db.execSQL("ALTER TABLE `voucher_items` ADD COLUMN `serialStatusDate` TEXT NOT NULL DEFAULT ''")
                }
                if (!hasColumn(db, "voucher_items", "serialFuelTypeOverride")) {
                    db.execSQL("ALTER TABLE `voucher_items` ADD COLUMN `serialFuelTypeOverride` TEXT NOT NULL DEFAULT ''")
                }
                if (!hasColumn(db, "voucher_items", "serialFuelTankCapacityOverride")) {
                    db.execSQL("ALTER TABLE `voucher_items` ADD COLUMN `serialFuelTankCapacityOverride` REAL")
                }
            }
        }

        val MIGRATION_16_17 = object : Migration(16, 17) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `personnel_records` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`warehouseId` INTEGER NOT NULL, " +
                        "`personNumber` TEXT NOT NULL, " +
                        "`personName` TEXT NOT NULL, " +
                        "`armedStatus` TEXT NOT NULL, " +
                        "`weaponNumber` TEXT NOT NULL, " +
                        "`mainUnit` TEXT NOT NULL, " +
                        "`subUnit` TEXT NOT NULL, " +
                        "`personStatus` TEXT NOT NULL, " +
                        "`statusDate` TEXT NOT NULL, " +
                        "`notes` TEXT NOT NULL, " +
                        "`createdAt` INTEGER NOT NULL, " +
                        "`updatedAt` INTEGER NOT NULL)"
                )
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_personnel_records_warehouseId_personNumber` ON `personnel_records` (`warehouseId`, `personNumber`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_personnel_records_warehouseId_weaponNumber` ON `personnel_records` (`warehouseId`, `weaponNumber`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_personnel_records_warehouseId_mainUnit_subUnit_personStatus_armedStatus` ON `personnel_records` (`warehouseId`, `mainUnit`, `subUnit`, `personStatus`, `armedStatus`)")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `personnel_lookup_options` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`warehouseId` INTEGER NOT NULL, " +
                        "`optionType` TEXT NOT NULL, " +
                        "`name` TEXT NOT NULL, " +
                        "`createdAt` INTEGER NOT NULL)"
                )
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_personnel_lookup_options_warehouseId_optionType_name` ON `personnel_lookup_options` (`warehouseId`, `optionType`, `name`)")
            }
        }

        val MIGRATION_17_18 = object : Migration(17, 18) {
            override fun migrate(db: SupportSQLiteDatabase) {
                if (!hasColumn(db, "personnel_records", "rank")) {
                    db.execSQL("ALTER TABLE `personnel_records` ADD COLUMN `rank` TEXT NOT NULL DEFAULT ''")
                }
            }
        }

        val MIGRATION_18_19 = object : Migration(18, 19) {
            override fun migrate(db: SupportSQLiteDatabase) {
                if (!hasColumn(db, "item_unit_serials", "isExcluded")) {
                    db.execSQL("ALTER TABLE `item_unit_serials` ADD COLUMN `isExcluded` INTEGER NOT NULL DEFAULT 0")
                }
                if (!hasColumn(db, "item_unit_serials", "exclusionDate")) {
                    db.execSQL("ALTER TABLE `item_unit_serials` ADD COLUMN `exclusionDate` TEXT NOT NULL DEFAULT ''")
                }
                if (!hasColumn(db, "item_unit_serials", "exclusionReason")) {
                    db.execSQL("ALTER TABLE `item_unit_serials` ADD COLUMN `exclusionReason` TEXT NOT NULL DEFAULT ''")
                }
                if (!hasColumn(db, "item_unit_serials", "exclusionAttachmentsJson")) {
                    db.execSQL("ALTER TABLE `item_unit_serials` ADD COLUMN `exclusionAttachmentsJson` TEXT NOT NULL DEFAULT '[]'")
                }
            }
        }

        val MIGRATION_19_20 = object : Migration(19, 20) {
            override fun migrate(db: SupportSQLiteDatabase) {
                if (!hasColumn(db, "personnel_records", "classification")) {
                    db.execSQL("ALTER TABLE `personnel_records` ADD COLUMN `classification` TEXT NOT NULL DEFAULT ''")
                }
            }
        }

        val MIGRATION_20_21 = object : Migration(20, 21) {
            override fun migrate(db: SupportSQLiteDatabase) {
                if (!hasColumn(db, "item_unit_serials", "receiverNameOverride")) {
                    db.execSQL("ALTER TABLE `item_unit_serials` ADD COLUMN `receiverNameOverride` TEXT DEFAULT NULL")
                }
            }
        }

        val MIGRATION_21_22 = object : Migration(21, 22) {
            override fun migrate(db: SupportSQLiteDatabase) {
                if (!hasColumn(db, "item_unit_serials", "inwardVoucherId")) {
                    db.execSQL("ALTER TABLE `item_unit_serials` ADD COLUMN `inwardVoucherId` INTEGER DEFAULT NULL")
                }
            }
        }

        val MIGRATION_22_23 = object : Migration(22, 23) {
            override fun migrate(db: SupportSQLiteDatabase) {
                if (!hasColumn(db, "personnel_records", "weaponNote")) {
                    db.execSQL("ALTER TABLE `personnel_records` ADD COLUMN `weaponNote` TEXT NOT NULL DEFAULT ''")
                }
            }
        }

        val MIGRATION_23_24 = object : Migration(23, 24) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_item_unit_serials_itemId_serialNumber` " +
                        "ON `item_unit_serials` (`itemId`, `serialNumber`)"
                )
            }
        }

        val MIGRATION_24_25 = object : Migration(24, 25) {
            override fun migrate(db: SupportSQLiteDatabase) {
                if (!hasColumn(db, "item_unit_serials", "quantity")) {
                    db.execSQL(
                        "ALTER TABLE `item_unit_serials` " +
                            "ADD COLUMN `quantity` INTEGER NOT NULL DEFAULT 1"
                    )
                }
                // Compress legacy ammunition rows that contain no unique serial number.
                // Keep one durable batch row per identical source/status group and retain
                // its voucher links, excluded state, metadata, and total physical quantity.
                db.execSQL("""
                    CREATE TEMP TABLE `ammo_serial_batch_groups` AS
                    SELECT
                        MIN(s.id) AS keepId,
                        s.warehouseId AS warehouseId,
                        s.itemId AS itemId,
                        s.subUnit AS subUnit,
                        s.status AS status,
                        s.statusDate AS statusDate,
                        s.fuelTypeOverride AS fuelTypeOverride,
                        s.fuelTankCapacityOverride AS fuelTankCapacityOverride,
                        s.notes AS notes,
                        s.disbursedVoucherId AS disbursedVoucherId,
                        s.isExcluded AS isExcluded,
                        s.exclusionDate AS exclusionDate,
                        s.exclusionReason AS exclusionReason,
                        s.exclusionAttachmentsJson AS exclusionAttachmentsJson,
                        s.receiverNameOverride AS receiverNameOverride,
                        s.inwardVoucherId AS inwardVoucherId,
                        SUM(s.quantity) AS totalQuantity,
                        MIN(s.unitIndex) AS firstUnitIndex,
                        MAX(s.updatedAt) AS latestUpdatedAt
                    FROM item_unit_serials AS s
                    INNER JOIN items AS i ON i.id = s.itemId
                    WHERE LOWER(TRIM(i.category)) LIKE '%ذخائر%'
                      AND TRIM(s.serialNumber) = ''
                    GROUP BY
                        s.warehouseId,
                        s.itemId,
                        s.subUnit,
                        s.status,
                        s.statusDate,
                        s.fuelTypeOverride,
                        s.fuelTankCapacityOverride,
                        s.notes,
                        s.disbursedVoucherId,
                        s.isExcluded,
                        s.exclusionDate,
                        s.exclusionReason,
                        s.exclusionAttachmentsJson,
                        s.receiverNameOverride,
                        s.inwardVoucherId
                    HAVING COUNT(*) > 1
                """.trimIndent())
                db.execSQL("""
                    UPDATE item_unit_serials
                    SET
                        quantity = (SELECT totalQuantity FROM ammo_serial_batch_groups WHERE keepId = item_unit_serials.id),
                        unitIndex = (SELECT firstUnitIndex FROM ammo_serial_batch_groups WHERE keepId = item_unit_serials.id),
                        updatedAt = (SELECT latestUpdatedAt FROM ammo_serial_batch_groups WHERE keepId = item_unit_serials.id)
                    WHERE id IN (SELECT keepId FROM ammo_serial_batch_groups)
                """.trimIndent())
                db.execSQL("""
                    DELETE FROM item_unit_serials
                    WHERE id IN (
                        SELECT s.id
                        FROM item_unit_serials AS s
                        INNER JOIN ammo_serial_batch_groups AS g
                            ON s.warehouseId = g.warehouseId
                            AND s.itemId = g.itemId
                            AND s.subUnit IS g.subUnit
                            AND s.status IS g.status
                            AND s.statusDate IS g.statusDate
                            AND s.fuelTypeOverride IS g.fuelTypeOverride
                            AND s.fuelTankCapacityOverride IS g.fuelTankCapacityOverride
                            AND s.notes IS g.notes
                            AND s.disbursedVoucherId IS g.disbursedVoucherId
                            AND s.isExcluded = g.isExcluded
                            AND s.exclusionDate IS g.exclusionDate
                            AND s.exclusionReason IS g.exclusionReason
                            AND s.exclusionAttachmentsJson IS g.exclusionAttachmentsJson
                            AND s.receiverNameOverride IS g.receiverNameOverride
                            AND s.inwardVoucherId IS g.inwardVoucherId
                        WHERE s.id <> g.keepId
                    )
                """.trimIndent())
                db.execSQL("DROP TABLE IF EXISTS ammo_serial_batch_groups")
            }
        }

        fun getDatabase(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "smart_inventory_database.db"
                )
                    .addMigrations(
                        MIGRATION_1_8,
                        MIGRATION_2_8,
                        MIGRATION_3_8,
                        MIGRATION_4_8,
                        MIGRATION_5_8,
                        MIGRATION_6_8,
                        MIGRATION_7_8,
                        MIGRATION_8_9,
                        MIGRATION_9_10,
                        MIGRATION_10_11,
                        MIGRATION_11_12,
                        MIGRATION_12_13,
                        MIGRATION_13_14,
                        MIGRATION_14_15,
                        MIGRATION_15_16,
                        MIGRATION_16_17,
                        MIGRATION_17_18,
                        MIGRATION_18_19,
                        MIGRATION_19_20,
                        MIGRATION_20_21,
                        MIGRATION_21_22,
                        MIGRATION_22_23,
                        MIGRATION_23_24,
                        MIGRATION_24_25
                    )
                    .fallbackToDestructiveMigrationOnDowngrade(true)
                    .build()
                INSTANCE = instance
                instance
            }
        }
    }
}
