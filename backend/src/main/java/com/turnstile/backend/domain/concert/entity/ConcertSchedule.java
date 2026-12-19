package com.turnstile.backend.domain.concert.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.turnstile.backend.global.common.BaseTimeEntity;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;

@TableName("concert_schedule")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ConcertSchedule extends BaseTimeEntity {

    @TableId(value = "id", type = IdType.AUTO)
    private Long id;

    @TableField("concert_id")
    private Long concertId;

    @TableField("concert_date")
    private LocalDateTime concertDate;

    @TableField("total_seats")
    private Integer totalSeats;

    public static boolean isReservable(LocalDateTime ticketingStartAt, LocalDateTime concertDate, LocalDateTime now) {
        return !now.isBefore(ticketingStartAt) && now.isBefore(concertDate);
    }

    public boolean isReservable(LocalDateTime ticketingStartAt, LocalDateTime now) {
        return isReservable(ticketingStartAt, this.concertDate, now);
    }
}
