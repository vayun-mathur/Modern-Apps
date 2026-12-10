/*
 * ST VL53L8CX 8x8 Multizone Histogram ToF Driver & AN6271 Liquid-Level Selector
 *
 * Implements:
 *   - DS14161 Rev 7 power-gated rail sequencing (U6 TLV75518P 1.8V + U7 TLV75533P 3.3V
 *     + U8/U9 PCA9306DCUR enabled simultaneously via TOF_PWR_EN P0.06)
 *   - Hardware identity probe (page 0x7FFF=0x00 -> reg 0x0000=0xF0, reg 0x0001=0x0C)
 *   - ST AN6271 / STSW-IMG039 center-4x4 (12 center zones) specular-peak liquid-level
 *     algorithm for clear still water vs agitated/turbid water inside 53 mm bottles
 *   - Optional ST STSW-IMG040 ULD firmware loader bridge (CONFIG_MA_BOTTLE_VL53L8CX_ULD)
 */
#include "tof_sensor.h"

#include <string.h>
#include <zephyr/drivers/i2c.h>
#include <zephyr/kernel.h>
#include <zephyr/logging/log.h>

#if IS_ENABLED(CONFIG_MA_BOTTLE_VL53L8CX_ULD)
#include "vl53l8cx_api.h"
#endif

LOG_MODULE_REGISTER(tof_sensor, LOG_LEVEL_INF);

/* VL53L8CX low-level register page switch & hardware ID registers (UM3109 / STSW-IMG040) */
#define VL53L8CX_REG_PAGE_SELECT          0x7FFFu
#define VL53L8CX_PAGE_IDENT               0x00u
#define VL53L8CX_PAGE_DEFAULT             0x02u
#define VL53L8CX_REG_DEVICE_ID            0x0000u
#define VL53L8CX_REG_REVISION_ID          0x0001u

/* Liquid-level filtering thresholds (ST AN6271 & TN1450) */
#define VL53L8CX_MAX_SIGMA_MM             6u
#define VL53L8CX_MIN_SIGNAL_KCPS          20u
#define VL53L8CX_SPECULAR_RATIO_NUM       2u   /* Peak >= 2.0x neighbor median -> specular */
#define VL53L8CX_MAX_SLOSH_SPREAD_MM      8u   /* +/-10-20 mL liquid jitter tolerance */
#define VL53L8CX_PWR_SETTLE_MS            10
#define VL53L8CX_FRAME_TIMEOUT_MS         150
#define VL53L8CX_BURST_SAMPLES            3
#define VL53L8CX_I2C_MAX_CHUNK            128u /* Safe for nRF52833 TWIM EasyDMA */

/*
 * ST AN6271 §4.1 & §4.4 center zones of interest in 8x8 layout:
 *        19, 20
 *    26, 27, 28, 29
 *    34, 35, 36, 37
 *        43, 44
 * Ordered with the innermost 2x2 zones (27, 28, 35, 36) first so narrow 53 mm
 * bottle mouths prioritize strictly perpendicular center returns over sidewalls.
 */
static const uint8_t k_an6271_center_zones[VL53L8CX_CENTER_ZONES] = {
	27u, 28u, 35u, 36u,
	19u, 20u, 26u, 29u, 34u, 37u, 43u, 44u,
};

static int vl53l8_write_u8(const struct device *i2c, uint16_t reg, uint8_t val)
{
	uint8_t buf[3] = {
		(uint8_t)(reg >> 8),
		(uint8_t)(reg & 0xFFu),
		val,
	};
	return i2c_write(i2c, buf, sizeof(buf), VL53L8CX_I2C_ADDR);
}

static int vl53l8_read_u8(const struct device *i2c, uint16_t reg, uint8_t *out)
{
	uint8_t addr[2] = { (uint8_t)(reg >> 8), (uint8_t)(reg & 0xFFu) };

	return i2c_write_read(i2c, VL53L8CX_I2C_ADDR, addr, sizeof(addr), out, 1);
}

static int vl53l8_power_on(struct tof_sensor_ctx *ctx)
{
	/*
	 * Asserting TOF_PWR_EN brings up U6 (1.8V CORE_1V8/IOVDD), U7 (3.3V AVDD),
	 * and U8/U9 (PCA9306 translators) simultaneously per DS14161 Section 3.3.
	 */
	int err = gpio_pin_set_dt(&ctx->pwr_en_gpio, 1);

	if (err < 0) {
		return err;
	}
	k_msleep(VL53L8CX_PWR_SETTLE_MS);
	return 0;
}

static void vl53l8_power_off(struct tof_sensor_ctx *ctx)
{
	/*
	 * Dropping TOF_PWR_EN removes AVDD + CORE_1V8 + IOVDD together and opens
	 * U8/U9 PCA9306 pass FETs, cutting VL53L8CX 55 uA LP-idle down to ~0.2 uA.
	 */
	(void)gpio_pin_set_dt(&ctx->pwr_en_gpio, 0);
}

static int vl53l8_probe_id(const struct device *i2c, uint8_t *dev_id, uint8_t *rev_id)
{
	int err = vl53l8_write_u8(i2c, VL53L8CX_REG_PAGE_SELECT, VL53L8CX_PAGE_IDENT);

	if (err < 0) {
		return err;
	}
	err = vl53l8_read_u8(i2c, VL53L8CX_REG_DEVICE_ID, dev_id);
	if (err == 0) {
		err = vl53l8_read_u8(i2c, VL53L8CX_REG_REVISION_ID, rev_id);
	}
	(void)vl53l8_write_u8(i2c, VL53L8CX_REG_PAGE_SELECT, VL53L8CX_PAGE_DEFAULT);
	return err;
}

static bool is_valid_an6271_status(uint8_t status)
{
	/* ST AN6271 §4.4 Note 3: status 5 (valid), 6 (wrap/low-conf), 9 (valid), 12 (merged) */
	return (status == 5u) || (status == 6u) || (status == 9u) || (status == 12u);
}

static void sort_u16(uint16_t *arr, int n)
{
	for (int i = 0; i < n - 1; i++) {
		for (int j = i + 1; j < n; j++) {
			if (arr[j] < arr[i]) {
				uint16_t tmp = arr[i];

				arr[i] = arr[j];
				arr[j] = tmp;
			}
		}
	}
}

static void sort_u32(uint32_t *arr, int n)
{
	for (int i = 0; i < n - 1; i++) {
		for (int j = i + 1; j < n; j++) {
			if (arr[j] < arr[i]) {
				uint32_t tmp = arr[i];

				arr[i] = arr[j];
				arr[j] = tmp;
			}
		}
	}
}

bool tof_select_liquid_zone(const struct tof_multizone_frame *frame, struct tof_sample *out)
{
	if (!frame || !out) {
		return false;
	}
	*out = (struct tof_sample){ .valid = false };

	uint16_t valid_dists[VL53L8CX_CENTER_ZONES];
	uint32_t valid_sigs[VL53L8CX_CENTER_ZONES];
	uint8_t valid_zones[VL53L8CX_CENTER_ZONES];
	int count = 0;
	int best_idx = -1;
	uint32_t max_signal = 0u;

	for (int i = 0; i < (int)VL53L8CX_CENTER_ZONES; i++) {
		uint8_t z = k_an6271_center_zones[i];
		uint8_t st = frame->target_status[z];
		uint8_t targets = frame->nb_targets[z];
		uint16_t dist = frame->distance_mm[z];
		uint16_t sigma = frame->sigma_mm[z];
		uint32_t sig = frame->signal_kcps_per_spad[z];

		if (targets == 0u || !is_valid_an6271_status(st)) {
			continue;
		}
		if (dist < VL53L8CX_MIN_DEADZONE_MM || sigma > VL53L8CX_MAX_SIGMA_MM ||
		    sig < VL53L8CX_MIN_SIGNAL_KCPS) {
			continue;
		}

		valid_dists[count] = dist;
		valid_sigs[count] = sig;
		valid_zones[count] = z;
		if (sig > max_signal) {
			max_signal = sig;
			best_idx = count;
		}
		count++;
	}

	if (count == 0 || best_idx < 0) {
		return false;
	}

	/*
	 * ST AN6271 §4.3: Distinguish specular still clear water (1-2 dominant
	 * perpendicular center zones far stronger than neighbors) from Lambertian
	 * agitated/turbid water (comparable signal across all center zones).
	 */
	bool is_specular = (count <= 2);

	if (!is_specular) {
		uint32_t others[VL53L8CX_CENTER_ZONES];
		int n_other = 0;

		for (int i = 0; i < count; i++) {
			if (i != best_idx) {
				others[n_other++] = valid_sigs[i];
			}
		}
		sort_u32(others, n_other);
		uint32_t med_other = others[n_other / 2];

		if (med_other == 0u ||
		    (uint64_t)max_signal >= ((uint64_t)med_other * VL53L8CX_SPECULAR_RATIO_NUM)) {
			is_specular = true;
		}
	}

	if (is_specular) {
		uint8_t z = valid_zones[best_idx];

		out->distance_mm = frame->distance_mm[z];
		out->sigma_mm = frame->sigma_mm[z];
		out->signal_kcps = (frame->signal_kcps_per_spad[z] > 0xFFFFu) ?
				   0xFFFFu : (uint16_t)frame->signal_kcps_per_spad[z];
		out->range_status = frame->target_status[z];
		out->selected_zone = z;
		out->specular_peak = true;
		out->valid = true;
		return true;
	}

	/* Lambertian / agitated water: median of valid center zones rejects ripples. */
	uint16_t sorted_dists[VL53L8CX_CENTER_ZONES];

	memcpy(sorted_dists, valid_dists, (size_t)count * sizeof(uint16_t));
	sort_u16(sorted_dists, count);
	uint16_t med_dist = sorted_dists[count / 2];
	uint8_t z_best = valid_zones[best_idx];

	out->distance_mm = med_dist;
	out->sigma_mm = frame->sigma_mm[z_best];
	out->signal_kcps = (max_signal > 0xFFFFu) ? 0xFFFFu : (uint16_t)max_signal;
	out->range_status = frame->target_status[z_best];
	out->selected_zone = z_best;
	out->specular_peak = false;
	out->valid = true;
	return true;
}

#if IS_ENABLED(CONFIG_MA_BOTTLE_VL53L8CX_ULD)
/*
 * STSW-IMG040 ULD Platform Transport (chunked to <= VL53L8CX_I2C_MAX_CHUNK bytes
 * per nRF52833 TWIM EasyDMA transfer).
 */
uint8_t VL53L8CX_RdByte(VL53L8CX_Platform *p_platform, uint16_t reg, uint8_t *p_value)
{
	return (vl53l8_read_u8(p_platform->i2c_dev, reg, p_value) == 0) ? 0u : 255u;
}

uint8_t VL53L8CX_WrByte(VL53L8CX_Platform *p_platform, uint16_t reg, uint8_t value)
{
	return (vl53l8_write_u8(p_platform->i2c_dev, reg, value) == 0) ? 0u : 255u;
}

uint8_t VL53L8CX_WrMulti(VL53L8CX_Platform *p_platform, uint16_t reg,
			 uint8_t *p_values, uint32_t size)
{
	uint8_t tx[2u + VL53L8CX_I2C_MAX_CHUNK];
	uint32_t off = 0u;

	while (off < size) {
		uint32_t chunk = size - off;

		if (chunk > VL53L8CX_I2C_MAX_CHUNK) {
			chunk = VL53L8CX_I2C_MAX_CHUNK;
		}
		uint16_t cur = (uint16_t)(reg + off);

		tx[0] = (uint8_t)(cur >> 8);
		tx[1] = (uint8_t)(cur & 0xFFu);
		memcpy(&tx[2], &p_values[off], chunk);
		if (i2c_write(p_platform->i2c_dev, tx, (size_t)(chunk + 2u),
			      VL53L8CX_I2C_ADDR) < 0) {
			return 255u;
		}
		off += chunk;
	}
	return 0u;
}

uint8_t VL53L8CX_RdMulti(VL53L8CX_Platform *p_platform, uint16_t reg,
			 uint8_t *p_values, uint32_t size)
{
	uint32_t off = 0u;

	while (off < size) {
		uint32_t chunk = size - off;

		if (chunk > VL53L8CX_I2C_MAX_CHUNK) {
			chunk = VL53L8CX_I2C_MAX_CHUNK;
		}
		uint16_t cur = (uint16_t)(reg + off);
		uint8_t addr[2] = { (uint8_t)(cur >> 8), (uint8_t)(cur & 0xFFu) };

		if (i2c_write_read(p_platform->i2c_dev, VL53L8CX_I2C_ADDR,
				   addr, sizeof(addr), &p_values[off], chunk) < 0) {
			return 255u;
		}
		off += chunk;
	}
	return 0u;
}

uint8_t VL53L8CX_WaitMs(VL53L8CX_Platform *p_platform, uint32_t time_ms)
{
	ARG_UNUSED(p_platform);
	k_msleep((int32_t)time_ms);
	return 0u;
}

static int vl53l8_capture_uld_burst(struct tof_sensor_ctx *ctx,
				    struct tof_sample shots[VL53L8CX_BURST_SAMPLES],
				    int *out_good)
{
	static VL53L8CX_Configuration uld_dev;
	static VL53L8CX_ResultsData uld_res;
	static struct tof_multizone_frame frame;

	memset(&uld_dev, 0, sizeof(uld_dev));
	uld_dev.platform.i2c_dev = ctx->i2c_dev;
	uld_dev.platform.address = (uint16_t)(VL53L8CX_I2C_ADDR << 1);

	uint8_t st = vl53l8cx_init(&uld_dev);

	if (st == 0u) {
		st = vl53l8cx_set_resolution(&uld_dev, VL53L8CX_RESOLUTION_8X8);
	}
	if (st == 0u) {
		st = vl53l8cx_set_ranging_mode(&uld_dev, VL53L8CX_RANGING_MODE_AUTONOMOUS);
	}
	if (st == 0u) {
		st = vl53l8cx_set_integration_time_ms(&uld_dev, ctx->integration_ms);
	}
	if (st == 0u) {
		st = vl53l8cx_set_ranging_frequency_hz(&uld_dev, 15u);
	}
	if (st == 0u) {
		st = vl53l8cx_start_ranging(&uld_dev);
	}
	if (st != 0u) {
		LOG_ERR("VL53L8CX ULD start failed (st=%u)", st);
		return -EIO;
	}

	int good = 0;

	for (int s = 0; s < VL53L8CX_BURST_SAMPLES; s++) {
		uint8_t ready = 0u;

		for (int t = 0; t < VL53L8CX_FRAME_TIMEOUT_MS; t += 5) {
			if (vl53l8cx_check_data_ready(&uld_dev, &ready) == 0u && ready) {
				break;
			}
			k_msleep(5);
		}
		if (!ready || vl53l8cx_get_ranging_data(&uld_dev, &uld_res) != 0u) {
			continue;
		}
		for (uint8_t z = 0u; z < VL53L8CX_GRID_ZONES; z++) {
			uint16_t idx = (uint16_t)(z * VL53L8CX_NB_TARGET_PER_ZONE);
			int16_t d = uld_res.distance_mm[idx];

			frame.distance_mm[z] = (d > 0) ? (uint16_t)d : 0u;
			frame.signal_kcps_per_spad[z] = uld_res.signal_per_spad[idx];
			frame.sigma_mm[z] = (uint16_t)(uld_res.range_sigma_mm[idx] >> 7);
			frame.target_status[z] = uld_res.target_status[idx];
			frame.nb_targets[z] = uld_res.nb_target_detected[z];
		}

		struct tof_sample sample = { 0 };

		if (tof_select_liquid_zone(&frame, &sample) && sample.valid) {
			shots[good++] = sample;
		}
	}

	(void)vl53l8cx_stop_ranging(&uld_dev);
	*out_good = good;
	return 0;
}
#endif /* CONFIG_MA_BOTTLE_VL53L8CX_ULD */

int tof_sensor_init(struct tof_sensor_ctx *ctx,
		    const struct device *i2c_dev,
		    const struct gpio_dt_spec *pwr_en_gpio,
		    const struct gpio_dt_spec *irq_gpio,
		    uint16_t integration_ms)
{
	if (!ctx || !i2c_dev || !pwr_en_gpio || !irq_gpio || !device_is_ready(i2c_dev) ||
	    !gpio_is_ready_dt(pwr_en_gpio) || !gpio_is_ready_dt(irq_gpio)) {
		return -ENODEV;
	}
	ctx->i2c_dev = i2c_dev;
	ctx->pwr_en_gpio = *pwr_en_gpio;
	ctx->irq_gpio = *irq_gpio;
	ctx->integration_ms = integration_ms;
	ctx->device_id = 0u;
	ctx->revision_id = 0u;
	ctx->initialized = false;

	int err = gpio_pin_configure_dt(&ctx->pwr_en_gpio, GPIO_OUTPUT_INACTIVE);

	if (err < 0) {
		return err;
	}
	err = gpio_pin_configure_dt(&ctx->irq_gpio, GPIO_INPUT);
	if (err < 0) {
		return err;
	}

	err = vl53l8_power_on(ctx);
	if (err < 0) {
		vl53l8_power_off(ctx);
		return err;
	}

	uint8_t dev_id = 0u;
	uint8_t rev_id = 0u;

	err = vl53l8_probe_id(ctx->i2c_dev, &dev_id, &rev_id);
	vl53l8_power_off(ctx);
	if (err < 0) {
		LOG_ERR("VL53L8CX I2C probe failed (%d)", err);
		return err;
	}
	if (dev_id != VL53L8CX_DEVICE_ID || rev_id != VL53L8CX_REVISION_ID) {
		LOG_ERR("Unexpected VL53L8CX ID 0x%02x/0x%02x (expected 0x%02x/0x%02x)",
			dev_id, rev_id, VL53L8CX_DEVICE_ID, VL53L8CX_REVISION_ID);
		return -EIO;
	}

	ctx->device_id = dev_id;
	ctx->revision_id = rev_id;
	ctx->initialized = true;
	LOG_INF("VL53L8CX ready (ID 0x%02x rev 0x%02x, integration %u ms)",
		dev_id, rev_id, ctx->integration_ms);
	return 0;
}

int tof_sensor_measure_median(struct tof_sensor_ctx *ctx, struct tof_sample *out)
{
	if (!ctx || !out || !ctx->initialized) {
		return -EINVAL;
	}
	*out = (struct tof_sample){ .valid = false };

#if !IS_ENABLED(CONFIG_MA_BOTTLE_VL53L8CX_ULD)
	LOG_WRN("VL53L8CX ULD (STSW-IMG040) not linked; set CONFIG_MA_BOTTLE_VL53L8CX_ULD=y");
	return -ENOTSUP;
#else
	int err = vl53l8_power_on(ctx);

	if (err < 0) {
		vl53l8_power_off(ctx);
		return err;
	}

	struct tof_sample shots[VL53L8CX_BURST_SAMPLES];
	int good = 0;

	err = vl53l8_capture_uld_burst(ctx, shots, &good);
	vl53l8_power_off(ctx);
	if (err < 0) {
		return err;
	}
	if (good < 2) {
		return -EAGAIN;
	}

	/* Sort valid AN6271 center-zone shots by distance to pick median & reject slosh. */
	for (int i = 0; i < good - 1; i++) {
		for (int j = i + 1; j < good; j++) {
			if (shots[j].distance_mm < shots[i].distance_mm) {
				struct tof_sample tmp = shots[i];

				shots[i] = shots[j];
				shots[j] = tmp;
			}
		}
	}

	uint16_t spread = (uint16_t)(shots[good - 1].distance_mm - shots[0].distance_mm);

	if (spread > VL53L8CX_MAX_SLOSH_SPREAD_MM) {
		LOG_WRN("VL53L8CX slosh rejected (spread=%u mm)", spread);
		return -EAGAIN;
	}

	*out = shots[good / 2];
	return 0;
#endif
}

uint16_t tof_distance_to_volume_ml(uint16_t distance_mm, const struct bottle_geometry *geom)
{
	if (!geom || geom->capacity_ml == 0u || geom->empty_dist_mm <= geom->full_dist_mm) {
		return 0u;
	}
	if (distance_mm >= geom->empty_dist_mm) {
		return 0u;
	}
	if (distance_mm <= geom->full_dist_mm) {
		return geom->capacity_ml;
	}

	uint32_t span_mm = (uint32_t)(geom->empty_dist_mm - geom->full_dist_mm);
	uint32_t fill_mm = (uint32_t)(geom->empty_dist_mm - distance_mm);
	uint32_t vol = (fill_mm * (uint32_t)geom->capacity_ml + (span_mm / 2u)) / span_mm;

	if (vol > geom->capacity_ml) {
		vol = geom->capacity_ml;
	}
	return (uint16_t)vol;
}

void tof_sip_tracker_init(struct tof_sip_tracker *tracker,
			  uint16_t min_sip_ml,
			  uint16_t min_refill_ml)
{
	if (!tracker) {
		return;
	}
	*tracker = (struct tof_sip_tracker){
		.has_baseline = false,
		.baseline_ml = 0u,
		.last_volume_ml = 0u,
		.last_distance_mm = 0u,
		.min_sip_ml = min_sip_ml,
		.min_refill_ml = min_refill_ml,
	};
}

struct tof_event tof_sip_tracker_update(struct tof_sip_tracker *tracker,
					const struct tof_sample *sample,
					const struct bottle_geometry *geom,
					bool upright)
{
	struct tof_event ev = { .type = TOF_EVENT_NONE };

	if (!tracker || !sample || !geom || !upright || !sample->valid) {
		return ev;
	}

	/* Enforce >= 40 mm top dead-zone and reject implausible open-lid readings. */
	if (sample->distance_mm < VL53L8CX_MIN_DEADZONE_MM ||
	    (uint32_t)sample->distance_mm > (uint32_t)geom->empty_dist_mm + 40u) {
		return ev;
	}

	uint16_t vol_ml = tof_distance_to_volume_ml(sample->distance_mm, geom);

	tracker->last_volume_ml = vol_ml;
	tracker->last_distance_mm = sample->distance_mm;
	ev.volume_ml = vol_ml;
	ev.distance_mm = sample->distance_mm;

	if (!tracker->has_baseline) {
		tracker->baseline_ml = vol_ml;
		tracker->has_baseline = true;
		return ev;
	}

	if (tracker->baseline_ml > vol_ml) {
		uint16_t drop_ml = (uint16_t)(tracker->baseline_ml - vol_ml);

		if (drop_ml >= tracker->min_sip_ml) {
			ev.type = TOF_EVENT_SIP;
			ev.delta_ml = drop_ml;
			tracker->baseline_ml = vol_ml;
		}
		/* Keep baseline unchanged on sub-threshold drops so small sips accumulate. */
	} else if (vol_ml > tracker->baseline_ml) {
		uint16_t rise_ml = (uint16_t)(vol_ml - tracker->baseline_ml);

		if (rise_ml >= tracker->min_refill_ml) {
			ev.type = TOF_EVENT_REFILL;
			ev.delta_ml = rise_ml;
			tracker->baseline_ml = vol_ml;
		}
	}

	return ev;
}
