package ru.example.cashback_service_practice.cashback.service;

import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;

/** Рассчитывает денежную сумму кешбэка. */
@Component
public class CashbackCalculator {
    /** Умножает сумму на процент и округляет до копеек по HALF_UP. */
    public BigDecimal calculate(BigDecimal purchaseAmount, BigDecimal percent) {
        return purchaseAmount.multiply(percent).movePointLeft(2).setScale(2, RoundingMode.HALF_UP);
    }
}
