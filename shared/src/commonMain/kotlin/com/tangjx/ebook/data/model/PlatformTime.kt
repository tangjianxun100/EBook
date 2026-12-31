/** 平台时间源：由各目标提供当前 Unix 毫秒时间戳，供领域模型默认值使用。 */
package com.tangjx.ebook.data.model

/** 返回当前系统的 Unix 毫秒时间戳。 */
expect fun currentTimeMillis(): Long
