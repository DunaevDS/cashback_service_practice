-- Стартовые правила кешбэка. Источник истины — PostgreSQL, Redis используется как горячий кэш.
INSERT INTO cashback_rules (category, promo_code, percent) VALUES
    ('ELECTRONICS', NULL, 5.0000),
    ('CLOTHING', NULL, 10.0000),
    ('GROCERY', NULL, 2.0000),
    ('BOOKS', NULL, 7.0000),
    (NULL, 'WB15', 15.0000),
    ('ELECTRONICS', 'ELECTRO20', 20.0000);
