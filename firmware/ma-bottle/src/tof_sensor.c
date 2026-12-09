/*
 * ST VL53L4CD Time-of-Flight I2C Driver & Sip/Refill State Machine
 *
 * Register addresses follow ST UM2931 / VL53L4CD ULD API (16-bit big-endian sub-address).
 */
#include "tof_sensor.h"

#include <zephyr/drivers/i2c.h>
#include <zephyr/kernel.h>
#include <zephyr/logging/log.h>

LOG_MODULE_REGISTER(tof_sensor, LOG_LEVEL_INF);

/* VL53L4CD 16-bit I2C register map */
#define VL53L4CD_REG_SOFT_RESET           0x0000u
#define VL53L4CD_REG_I2C_SLAVE_ADDR       0x0001u
#define VL53L4CD_REG_VHV_CONFIG_TIMEOUT   0x0008u
#define VL53L4CD_REG_GPIO_HV_MUX_CTRL     0x0030u
#define VL53L4CD_REG_GPIO_TIO_HV_STATUS   0x0031u
#define VL53L4CD_REG_RANGE_CONFIG_A       0x005Eu
#define VL53L4CD_REG_RANGE_CONFIG_B       0x0061u
#define VL53L4CD_REG_INTERMEASUREMENT_MS  0x006Cu
#define VL53L4CD_REG_SYSTEM_INT_CLEAR     0x0086u
#define VL53L4CD_REG_SYSTEM_START         0x0087u
#define VL53L4CD_REG_RESULT_RANGE_STATUS  0x0089u
#define VL53L4CD_REG_RESULT_SIGNAL_RATE   0x008Cu
#define VL53L4CD_REG_RESULT_SIGMA         0x008Eu
#define VL53L4CD_REG_RESULT_DISTANCE      0x0096u
#define VL53L4CD_REG_FIRMWARE_STATUS      0x00E5u
#define VL53L4CD_REG_IDENT_MODEL_ID       0x010Fu

/* Quality thresholds for liquid surface ranging through a 1 mm PC window */
#define VL53L4CD_RANGE_STATUS_VALID       9u   /* Raw status code 9 -> OK (0) in ST ULD */
#define VL53L4CD_MAX_SIGMA_MM             4u
#define VL53L4CD_MIN_SIGNAL_KCPS          100u
#define VL53L4CD_MAX_SLOSH_SPREAD_MM      5u
#define VL53L4CD_BOOT_TIMEOUT_MS          30
#define VL53L4CD_MEASURE_TIMEOUT_MS       100
#define VL53L4CD_BURST_SAMPLES            3

static int vl53_write_u8(const struct device *i2c, uint16_t reg, uint8_t val)
{
	uint8_t buf[3] = {
		(uint8_t)(reg >> 8),
		(uint8_t)(reg & 0xFFu),
		val,
	};
	return i2c_write(i2c, buf, sizeof(buf), VL53L4CD_I2C_ADDR);
}

static int vl53_write_u16(const struct device *i2c, uint16_t reg, uint16_t val)
{
	uint8_t buf[4] = {
		(uint8_t)(reg >> 8),
		(uint8_t)(reg & 0xFFu),
		(uint8_t)(val >> 8),
		(uint8_t)(val & 0xFFu),
	};
	return i2c_write(i2c, buf, sizeof(buf), VL53L4CD_I2C_ADDR);
}

static int vl53_read_u8(const struct device *i2c, uint16_t reg, uint8_t *out)
{
	uint8_t addr[2] = { (uint8_t)(reg >> 8), (uint8_t)(reg & 0xFFu) };
	return i2c_write_read(i2c, VL53L4CD_I2C_ADDR, addr, sizeof(addr), out, 1);
}

static int vl53_read_u16(const struct device *i2c, uint16_t reg, uint16_t *out)
{
	uint8_t addr[2] = { (uint8_t)(reg >> 8), (uint8_t)(reg & 0xFFu) };
	uint8_t rx[2] = { 0, 0 };
	int err = i2c_write_read(i2c, VL53L4CD_I2C_ADDR, addr, sizeof(addr), rx, sizeof(rx));

	if (err == 0) {
		*out = (uint16_t)(((uint16_t)rx[0] << 8) | rx[1]);
	}
	return err;
}

static int vl53_power_on_and_boot(struct tof_sensor_ctx *ctx)
{
	int err = gpio_pin_set_dt(&ctx->xshut_gpio, 1);

	if (err < 0) {
		return err;
	}
	k_msleep(2);

	for (int waited = 0; waited < VL53L4CD_BOOT_TIMEOUT_MS; waited += 2) {
		uint8_t status = 0;

		err = vl53_read_u8(ctx->i2c_dev, VL53L4CD_REG_FIRMWARE_STATUS, &status);
		if (err == 0 && (status & 0x03u) == 0x03u) {
			return 0;
		}
		k_msleep(2);
	}
	return -ETIMEDOUT;
}

static void vl53_power_off(struct tof_sensor_ctx *ctx)
{
	(void)gpio_pin_set_dt(&ctx->xshut_gpio, 0);
}

static int vl53_configure_budget(struct tof_sensor_ctx *ctx)
{
	/*
	 * VL53L4CD macro-period timing budget (15 ms default):
	 * Configure Range Config A/B for short-range indoor high-accuracy liquid sensing
	 * and zero inter-measurement delay (single-shot burst).
	 */
	uint16_t encoded_budget = (ctx->timing_budget_ms <= 15u) ? 0x01AEu : 0x035Cu;
	int err = vl53_write_u16(ctx->i2c_dev, VL53L4CD_REG_RANGE_CONFIG_A, encoded_budget);

	if (err < 0) {
		return err;
	}
	err = vl53_write_u16(ctx->i2c_dev, VL53L4CD_REG_RANGE_CONFIG_B, encoded_budget);
	if (err < 0) {
		return err;
	}
	return vl53_write_u16(ctx->i2c_dev, VL53L4CD_REG_INTERMEASUREMENT_MS, 0x0000u);
}

static int vl53_take_single_shot(struct tof_sensor_ctx *ctx, struct tof_sample *out)
{
	uint8_t mux_ctrl = 0;
	int err = vl53_read_u8(ctx->i2c_dev, VL53L4CD_REG_GPIO_HV_MUX_CTRL, &mux_ctrl);

	if (err < 0) {
		return err;
	}
	uint8_t int_polarity = ((mux_ctrl & 0x10u) == 0u) ? 1u : 0u;

	err = vl53_write_u8(ctx->i2c_dev, VL53L4CD_REG_SYSTEM_INT_CLEAR, 0x01u);
	if (err < 0) {
		return err;
	}
	/* Start single-shot ranging (0x40 continuous, stopped immediately on result). */
	err = vl53_write_u8(ctx->i2c_dev, VL53L4CD_REG_SYSTEM_START, 0x40u);
	if (err < 0) {
		return err;
	}

	bool ready = false;

	for (int elapsed = 0; elapsed < VL53L4CD_MEASURE_TIMEOUT_MS; elapsed += 2) {
		uint8_t gpio_status = 0;

		err = vl53_read_u8(ctx->i2c_dev, VL53L4CD_REG_GPIO_TIO_HV_STATUS, &gpio_status);
		if (err == 0 && (gpio_status & 0x01u) == int_polarity) {
			ready = true;
			break;
		}
		k_msleep(2);
	}

	(void)vl53_write_u8(ctx->i2c_dev, VL53L4CD_REG_SYSTEM_START, 0x00u);
	if (!ready) {
		return -ETIMEDOUT;
	}

	uint8_t raw_status = 0;
	uint16_t raw_dist = 0;
	uint16_t raw_sigma = 0;
	uint16_t raw_signal = 0;

	err = vl53_read_u8(ctx->i2c_dev, VL53L4CD_REG_RESULT_RANGE_STATUS, &raw_status);
	if (err == 0) {
		err = vl53_read_u16(ctx->i2c_dev, VL53L4CD_REG_RESULT_DISTANCE, &raw_dist);
	}
	if (err == 0) {
		err = vl53_read_u16(ctx->i2c_dev, VL53L4CD_REG_RESULT_SIGMA, &raw_sigma);
	}
	if (err == 0) {
		err = vl53_read_u16(ctx->i2c_dev, VL53L4CD_REG_RESULT_SIGNAL_RATE, &raw_signal);
	}
	(void)vl53_write_u8(ctx->i2c_dev, VL53L4CD_REG_SYSTEM_INT_CLEAR, 0x01u);

	if (err < 0) {
		return err;
	}

	uint8_t code = raw_status & 0x1Fu;

	out->range_status = (code == VL53L4CD_RANGE_STATUS_VALID) ? 0u : code;
	out->distance_mm = raw_dist;
	out->sigma_mm = (uint16_t)(raw_sigma / 4u); /* ST 14.2 fixed-point mm */
	out->signal_kcps = (uint16_t)(raw_signal * 8u);
	out->valid = (out->range_status == 0u) &&
		     (out->sigma_mm <= VL53L4CD_MAX_SIGMA_MM) &&
		     (out->signal_kcps >= VL53L4CD_MIN_SIGNAL_KCPS);
	return 0;
}

int tof_sensor_init(struct tof_sensor_ctx *ctx,
		    const struct device *i2c_dev,
		    const struct gpio_dt_spec *xshut_gpio,
		    const struct gpio_dt_spec *irq_gpio,
		    uint16_t timing_budget_ms)
{
	if (!ctx || !i2c_dev || !device_is_ready(i2c_dev)) {
		return -ENODEV;
	}
	ctx->i2c_dev = i2c_dev;
	ctx->xshut_gpio = *xshut_gpio;
	ctx->irq_gpio = *irq_gpio;
	ctx->timing_budget_ms = timing_budget_ms;
	ctx->initialized = false;

	int err = gpio_pin_configure_dt(&ctx->xshut_gpio, GPIO_OUTPUT_INACTIVE);

	if (err < 0) {
		return err;
	}
	err = gpio_pin_configure_dt(&ctx->irq_gpio, GPIO_INPUT);
	if (err < 0) {
		return err;
	}

	err = vl53_power_on_and_boot(ctx);
	if (err < 0) {
		vl53_power_off(ctx);
		LOG_ERR("VL53L4CD boot failed (%d)", err);
		return err;
	}

	uint16_t model_id = 0;

	err = vl53_read_u16(ctx->i2c_dev, VL53L4CD_REG_IDENT_MODEL_ID, &model_id);
	vl53_power_off(ctx);
	if (err < 0) {
		LOG_ERR("VL53L4CD ID read failed (%d)", err);
		return err;
	}
	if (model_id != VL53L4CD_MODEL_ID) {
		LOG_ERR("Unexpected ToF ID 0x%04x (expected 0x%04x)", model_id, VL53L4CD_MODEL_ID);
		return -EIO;
	}

	ctx->initialized = true;
	LOG_INF("VL53L4CD ready (ID 0x%04x, budget %u ms)", model_id, ctx->timing_budget_ms);
	return 0;
}

int tof_sensor_measure_median(struct tof_sensor_ctx *ctx, struct tof_sample *out)
{
	if (!ctx || !out || !ctx->initialized) {
		return -EINVAL;
	}
	*out = (struct tof_sample){ .valid = false };

	int err = vl53_power_on_and_boot(ctx);

	if (err < 0) {
		vl53_power_off(ctx);
		return err;
	}
	err = vl53_configure_budget(ctx);
	if (err < 0) {
		vl53_power_off(ctx);
		return err;
	}

	struct tof_sample shots[VL53L4CD_BURST_SAMPLES];
	int good = 0;

	for (int i = 0; i < VL53L4CD_BURST_SAMPLES; i++) {
		struct tof_sample s = { 0 };

		if (vl53_take_single_shot(ctx, &s) == 0 && s.valid) {
			shots[good++] = s;
		}
	}
	vl53_power_off(ctx);

	if (good < 2) {
		return -EAGAIN;
	}

	/* Sort the valid shots by distance to pick median and reject slosh ripple. */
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

	if (spread > VL53L4CD_MAX_SLOSH_SPREAD_MM) {
		LOG_WRN("ToF slosh rejected (spread=%u mm)", spread);
		return -EAGAIN;
	}

	*out = shots[good / 2];
	return 0;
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

	/* Guard against implausible readings (e.g. lid sitting off bottle on a table). */
	if (sample->distance_mm > (uint16_t)(geom->empty_dist_mm + 40u)) {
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
