package kr.kaiwa.daily;

import java.util.Calendar;
import java.util.TimeZone;

/** 알람 시각 계산. 안드로이드 기능을 쓰지 않아 따로 시험할 수 있다. */
final class Plan {
  static final int REPEATS = 3; // 학습을 시작하지 않을 때 다시 알리는 최대 횟수

  /** now 이후 처음으로 정한 요일(비트 0이 일요일)의 h시 m분이 되는 때. 요일이 없으면 0. */
  static long nextRegular(long now, int h, int m, int days, TimeZone z) {
    for (int i = 0; i <= 7; i++) {
      Calendar c = Calendar.getInstance(z);
      c.setTimeInMillis(now);
      c.add(Calendar.DAY_OF_MONTH, i);
      c.set(Calendar.HOUR_OF_DAY, h);
      c.set(Calendar.MINUTE, m);
      c.set(Calendar.SECOND, 0);
      c.set(Calendar.MILLISECOND, 0);
      if (c.getTimeInMillis() > now && (days >> (c.get(Calendar.DAY_OF_WEEK) - 1) & 1) == 1) return c.getTimeInMillis();
    }
    return 0;
  }

  /** 정기 알람과 다시 알림 가운데 먼저 오는 것. 이미 지난 다시 알림은 무시한다. */
  static long next(long now, long regular, long snooze) {
    if (snooze <= now) return regular;
    return regular == 0 ? snooze : Math.min(regular, snooze);
  }

  /** 지금 울린 것이 다시 알림이면 이어서 세고, 정기 알람이면 0부터 센다. */
  static int count(long now, long snooze, int count) {
    return snooze > 0 && now >= snooze - 1000 ? count : 0;
  }

  /** 다음에 다시 알릴 시각. 다시 알리지 않으면 0. */
  static long again(long now, int minutes, int count) {
    return minutes > 0 && count < REPEATS ? now + minutes * 60000L : 0;
  }
}
