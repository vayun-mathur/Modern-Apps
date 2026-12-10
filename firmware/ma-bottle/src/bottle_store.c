/*
 * NVS-Backed Bottle Geometry Calibration & 128-Entry Offline Sip Ring Buffer
 */
#include "bottle_store.h"

#include <string.h>
#include <zephyr/drivers/flash.h>
#include <zephyr/fs/nvs.h>
#include <zephyr/kernel.h>
#include <zephyr/logging/log.h>
#include <zephyr/storage/flash_map.h>

LOG_MODULE_REGISTER(bottle_store, LOG_LEVEL_INF);

#define NVS_ID_GEOMETRY  0x0001u
#define NVS_ID_RING_META 0x0002u
#define NVS_ID_LOG_BASE  0x0100u /* 0x0100 .. 0x017F -> 128 fixed ring slots */

#define STORE_MAGIC      0x4D414231u /* "MAB1" */

struct persisted_geometry {
	uint32_t magic;
	uint16_t empty_dist_mm;
	uint16_t full_dist_mm;
	uint16_t capacity_ml;
	uint16_t inner_diam_mm;
};

struct persisted_ring_meta {
	uint32_t magic;
	uint16_t next_seq;  /* Next sequence number to assign on append */
	uint16_t tail_seq;  /* Oldest unacknowledged sequence number */
	uint8_t count;      /* Number of unread entries (0..128) */
	uint8_t reserved[3];
};

static K_MUTEX_DEFINE(g_store_lock);
static struct nvs_fs g_nvs;
static bool g_mounted;
static struct bottle_geometry g_geom;
static struct persisted_ring_meta g_ring;

static inline uint16_t slot_nvs_id(uint16_t seq)
{
	return (uint16_t)(NVS_ID_LOG_BASE + (seq % BOTTLE_STORE_RING_CAPACITY));
}

static void load_default_geometry(struct bottle_geometry *out)
{
	out->empty_dist_mm = CONFIG_MA_BOTTLE_DEFAULT_EMPTY_MM;
	out->full_dist_mm = CONFIG_MA_BOTTLE_DEFAULT_FULL_MM;
	out->capacity_ml = CONFIG_MA_BOTTLE_DEFAULT_CAPACITY_ML;
	out->inner_diam_mm = CONFIG_MA_BOTTLE_DEFAULT_INNER_DIAM_MM;
}

static int persist_ring_meta(void)
{
	if (!g_mounted) {
		return -ENODEV;
	}
	ssize_t rc = nvs_write(&g_nvs, NVS_ID_RING_META, &g_ring, sizeof(g_ring));

	return (rc < 0) ? (int)rc : 0;
}

int bottle_store_init(void)
{
	struct flash_pages_info page_info;
	const struct device *flash_dev = FIXED_PARTITION_DEVICE(storage_partition);

	if (!device_is_ready(flash_dev)) {
		LOG_ERR("Flash device not ready");
		return -ENODEV;
	}

	g_nvs.flash_device = flash_dev;
	g_nvs.offset = FIXED_PARTITION_OFFSET(storage_partition);

	int err = flash_get_page_info_by_offs(flash_dev, g_nvs.offset, &page_info);

	if (err < 0) {
		LOG_ERR("flash_get_page_info_by_offs failed (%d)", err);
		return err;
	}

	if (page_info.size == 0u ||
	    (FIXED_PARTITION_SIZE(storage_partition) / page_info.size) < 2u) {
		LOG_ERR("storage_partition too small for NVS (%u bytes, page %u)",
			(unsigned int)FIXED_PARTITION_SIZE(storage_partition),
			(unsigned int)page_info.size);
		return -EINVAL;
	}

	g_nvs.sector_size = page_info.size;
	g_nvs.sector_count = FIXED_PARTITION_SIZE(storage_partition) / page_info.size;

	k_mutex_lock(&g_store_lock, K_FOREVER);
	err = nvs_mount(&g_nvs);
	if (err < 0) {
		k_mutex_unlock(&g_store_lock);
		LOG_ERR("nvs_mount failed (%d)", err);
		return err;
	}
	g_mounted = true;

	/* Load geometry or fall back to Kconfig defaults */
	struct persisted_geometry pg = { 0 };
	ssize_t rc = nvs_read(&g_nvs, NVS_ID_GEOMETRY, &pg, sizeof(pg));

	if (rc == (ssize_t)sizeof(pg) && pg.magic == STORE_MAGIC &&
	    pg.empty_dist_mm > pg.full_dist_mm && pg.capacity_ml > 0u) {
		g_geom.empty_dist_mm = pg.empty_dist_mm;
		g_geom.full_dist_mm = pg.full_dist_mm;
		g_geom.capacity_ml = pg.capacity_ml;
		g_geom.inner_diam_mm = pg.inner_diam_mm;
	} else {
		load_default_geometry(&g_geom);
	}

	/* Load ring metadata or initialize empty */
	rc = nvs_read(&g_nvs, NVS_ID_RING_META, &g_ring, sizeof(g_ring));
	if (rc != (ssize_t)sizeof(g_ring) || g_ring.magic != STORE_MAGIC ||
	    g_ring.count > BOTTLE_STORE_RING_CAPACITY ||
	    (uint16_t)(g_ring.next_seq - g_ring.tail_seq) != (uint16_t)g_ring.count) {
		g_ring = (struct persisted_ring_meta){
			.magic = STORE_MAGIC,
			.next_seq = 1u,
			.tail_seq = 1u,
			.count = 0u,
		};
		(void)persist_ring_meta();
	}

	LOG_INF("Store ready: cap=%u mL (%u..%u mm), pending_sips=%u",
		g_geom.capacity_ml, g_geom.full_dist_mm, g_geom.empty_dist_mm, g_ring.count);
	k_mutex_unlock(&g_store_lock);
	return 0;
}

void bottle_store_get_geometry(struct bottle_geometry *out)
{
	if (!out) {
		return;
	}
	k_mutex_lock(&g_store_lock, K_FOREVER);
	*out = g_geom;
	k_mutex_unlock(&g_store_lock);
}

int bottle_store_save_geometry(const struct bottle_geometry *geom)
{
	if (!geom || geom->empty_dist_mm <= geom->full_dist_mm || geom->capacity_ml == 0u) {
		return -EINVAL;
	}
	k_mutex_lock(&g_store_lock, K_FOREVER);
	if (!g_mounted) {
		g_geom = *geom;
		k_mutex_unlock(&g_store_lock);
		return 0;
	}
	struct persisted_geometry pg = {
		.magic = STORE_MAGIC,
		.empty_dist_mm = geom->empty_dist_mm,
		.full_dist_mm = geom->full_dist_mm,
		.capacity_ml = geom->capacity_ml,
		.inner_diam_mm = geom->inner_diam_mm,
	};
	ssize_t rc = nvs_write(&g_nvs, NVS_ID_GEOMETRY, &pg, sizeof(pg));

	if (rc >= 0) {
		g_geom = *geom;
	}
	k_mutex_unlock(&g_store_lock);
	return (rc < 0) ? (int)rc : 0;
}

int bottle_store_append_sip(struct ma_bottle_sip_record *rec)
{
	if (!rec) {
		return -EINVAL;
	}
	k_mutex_lock(&g_store_lock, K_FOREVER);
	if (!g_mounted) {
		k_mutex_unlock(&g_store_lock);
		return -EINVAL;
	}

	struct persisted_ring_meta prev = g_ring;
	uint16_t seq = g_ring.next_seq;

	rec->version = MA_BOTTLE_PROTO_VERSION;
	rec->seq = seq;

	uint8_t wire[MA_BOTTLE_SIP_RECORD_LEN];

	ma_bottle_encode_sip_record(rec, wire);

	ssize_t rc = nvs_write(&g_nvs, slot_nvs_id(seq), wire, sizeof(wire));

	if (rc < 0) {
		k_mutex_unlock(&g_store_lock);
		LOG_ERR("NVS sip write seq=%u failed (%zd)", seq, rc);
		return (int)rc;
	}

	g_ring.next_seq = (uint16_t)(seq + 1u);
	if (g_ring.count < BOTTLE_STORE_RING_CAPACITY) {
		g_ring.count++;
	} else {
		/* Ring full: evict oldest unread entry */
		g_ring.tail_seq = (uint16_t)(g_ring.tail_seq + 1u);
	}
	int err = persist_ring_meta();

	if (err < 0) {
		g_ring = prev;
	}
	k_mutex_unlock(&g_store_lock);
	return err;
}

uint8_t bottle_store_pending_count(void)
{
	k_mutex_lock(&g_store_lock, K_FOREVER);
	uint8_t cnt = g_ring.count;

	k_mutex_unlock(&g_store_lock);
	return cnt;
}

int bottle_store_iter_pending(bottle_store_iter_cb cb, void *user_data)
{
	if (!cb) {
		return -EINVAL;
	}
	k_mutex_lock(&g_store_lock, K_FOREVER);
	if (!g_mounted) {
		k_mutex_unlock(&g_store_lock);
		return -EINVAL;
	}
	uint16_t start_seq = g_ring.tail_seq;
	uint8_t total = g_ring.count;

	k_mutex_unlock(&g_store_lock);

	for (uint8_t i = 0; i < total; i++) {
		uint16_t seq = (uint16_t)(start_seq + i);
		uint8_t wire[MA_BOTTLE_SIP_RECORD_LEN];
		ssize_t rc;

		k_mutex_lock(&g_store_lock, K_FOREVER);
		/* Skip records already acknowledged concurrently by BLE drain-ack. */
		if ((uint16_t)(seq - g_ring.tail_seq) >= (uint16_t)g_ring.count) {
			k_mutex_unlock(&g_store_lock);
			continue;
		}
		rc = nvs_read(&g_nvs, slot_nvs_id(seq), wire, sizeof(wire));
		k_mutex_unlock(&g_store_lock);

		if (rc != (ssize_t)sizeof(wire)) {
			continue;
		}
		struct ma_bottle_sip_record rec = {
			.version = wire[0],
			.flags = wire[1],
			.seq = ma_get_le16(&wire[2]),
			.timestamp_s = ma_get_le32(&wire[4]),
			.amount_ml = ma_get_le16(&wire[8]),
			.temp_deci_c = (int16_t)ma_get_le16(&wire[10]),
			.tds_ppm = ma_get_le16(&wire[12]),
			.remaining_ml = ma_get_le16(&wire[14]),
		};
		int stop = cb(&rec, user_data);

		if (stop != 0) {
			return stop;
		}
	}
	return 0;
}

int bottle_store_ack_seq(uint16_t ack_seq)
{
	k_mutex_lock(&g_store_lock, K_FOREVER);
	if (!g_mounted || g_ring.count == 0u) {
		k_mutex_unlock(&g_store_lock);
		return 0;
	}

	struct persisted_ring_meta prev = g_ring;
	/* Compute modular distance from tail_seq to ack_seq (inclusive). */
	uint16_t dist = (uint16_t)(ack_seq - g_ring.tail_seq);

	if (dist >= g_ring.count) {
		/* Either already acknowledged (wrap behind tail) or out of range. */
		int16_t signed_delta = (int16_t)(ack_seq - g_ring.tail_seq);

		if (signed_delta < 0) {
			k_mutex_unlock(&g_store_lock);
			return 0;
		}
		/* Acked past newest: clear all pending. */
		int cleared = g_ring.count;

		g_ring.tail_seq = g_ring.next_seq;
		g_ring.count = 0u;
		int err = persist_ring_meta();

		if (err < 0) {
			g_ring = prev;
		}
		k_mutex_unlock(&g_store_lock);
		return (err < 0) ? err : cleared;
	}

	uint8_t advance = (uint8_t)(dist + 1u);

	g_ring.tail_seq = (uint16_t)(g_ring.tail_seq + advance);
	g_ring.count = (uint8_t)(g_ring.count - advance);

	int err = persist_ring_meta();

	if (err < 0) {
		g_ring = prev;
	}
	k_mutex_unlock(&g_store_lock);
	return (err < 0) ? err : (int)advance;
}
