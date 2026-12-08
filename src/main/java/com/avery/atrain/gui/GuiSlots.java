package com.avery.atrain.gui;

import org.bukkit.inventory.Inventory;

/** 統一 GUI 底部操作列槽位，避免返回鍵覆蓋建立按鈕 */
public final class GuiSlots {
  public static final int CREATE = 49;
  public static final int PREV_PAGE = 45;
  public static final int NEXT_PAGE = 53;

  public static final int STATION_ENGLISH_NAME = 13;
  public static final int STATION_SIGN_HINT = 37;
  public static final int STATION_PUBLIC_TOGGLE = 41;
  public static final int STATION_FARE_MODE = 42;
  public static final int STATION_FARE_AMOUNT = 43;

  private GuiSlots() {}

  public static int back(Inventory inv) {
    return inv.getSize() >= 54 ? 48 : inv.getSize() - 5;
  }
}
