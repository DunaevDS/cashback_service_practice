package ru.example.cashback_service_practice.cashback.service;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Модульные тесты расчёта кешбэка {@link CashbackCalculator}.
 */
class CashbackCalculatorTest {

    private final CashbackCalculator calculator = new CashbackCalculator();

    /** Конструктор по умолчанию для JUnit. */
    CashbackCalculatorTest() {
    }

    /** Проверяет базовый расчёт: 5% от 1000.00 равно 50.00. */
    @Test
    void calculatesFivePercentOfThousand() {
        BigDecimal result = calculator.calculate(new BigDecimal("1000.00"), new BigDecimal("5.0000"));

        assertThat(result).isEqualTo(new BigDecimal("50.00"));
    }

    /** Проверяет округление HALF_UP вверх: 10.05 * 10% = 1.005 -> 1.01. */
    @Test
    void roundsHalfUp() {
        BigDecimal result = calculator.calculate(new BigDecimal("10.05"), new BigDecimal("10"));

        assertThat(result).isEqualTo(new BigDecimal("1.01"));
    }

    /** Проверяет округление HALF_UP вниз: 99.99 * 7% = 6.9993 -> 7.00. */
    @Test
    void roundsToWholeMoneyValue() {
        BigDecimal result = calculator.calculate(new BigDecimal("99.99"), new BigDecimal("7"));

        assertThat(result).isEqualTo(new BigDecimal("7.00"));
    }

    /** Проверяет, что результат всегда имеет масштаб 2 знака после запятой. */
    @Test
    void alwaysReturnsScaleTwo() {
        BigDecimal result = calculator.calculate(new BigDecimal("123.45"), new BigDecimal("12.5"));

        assertThat(result.scale()).isEqualTo(2);
        assertThat(result).isEqualTo(new BigDecimal("15.43"));
    }

    /** Проверяет граничный случай: очень маленькая сумма округляется до 0.00. */
    @Test
    void roundsTinyAmountToZero() {
        BigDecimal result = calculator.calculate(new BigDecimal("0.01"), new BigDecimal("1"));

        assertThat(result).isEqualTo(new BigDecimal("0.00"));
    }
}
