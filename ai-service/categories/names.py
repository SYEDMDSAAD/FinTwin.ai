"""The categories FinTwin's models may answer, with what each covers."""

# What each category covers, in the model's prompt. Rules already handle
# people, own-account transfers and income, so those aren't offered here.
CATEGORIES = {
    "Food": "restaurants, cafes, food delivery, sweets, bakeries",
    "Groceries": "supermarkets, kirana, fruit and vegetables, quick-commerce grocery",
    "Travel": "flights, trains, hotels, holidays",
    "Transport": "cabs, fuel, metro, bus, parking, vehicle service",
    "Shopping": "clothes, electronics, online stores, sports goods, eyewear",
    "Bills": "phone, internet, electricity, gas, water, DTH, government fees",
    "Entertainment": "movies, events, streaming, games",
    "Housing": "rent, maintenance, home services, repairs",
    "Health": "hospitals, pharmacies, clinics, gyms, diagnostics",
    "Education": "schools, colleges, courses, books, exam fees",
    "EMI": "loan and credit repayments",
    "Investments": "brokers, mutual funds, SIPs, gold, trading apps",
}
