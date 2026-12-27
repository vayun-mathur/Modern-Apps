package com.vayunmathur.recipes.domain

/**
 * Curated offline starter catalog bundled directly in the APK so MA Recipes is immediately
 * useful before downloading the full `.marecipes` SQLite + FTS5 dataset.
 */
object StarterRecipes {
    /** Built-in starter recipes covering quick, high-protein, vegetarian, and everyday meals. */
    val ALL: List<RecipeItem> =
        listOf(
            starter(
                id = 1L,
                title = "Lemon Herb Baked Salmon",
                description = "Flaky oven-baked salmon with garlic, lemon zest, and fresh dill.",
                cuisine = "Mediterranean",
                category = "Dinner",
                tags = listOf("quick", "high-protein", "seafood", "gluten-free"),
                prep = 8,
                cook = 14,
                servings = 2.0,
                ingredients =
                    listOf(
                        "2 salmon fillets (170 g each)",
                        "1 1/2 tbsp olive oil",
                        "2 cloves garlic, minced",
                        "1 lemon, zested and sliced",
                        "2 tbsp fresh dill, chopped",
                        "1/2 tsp kosher salt",
                        "1/4 tsp black pepper",
                    ),
                steps =
                    listOf(
                        "Preheat oven to 400°F (205°C) and line a baking sheet with parchment.",
                        "Whisk olive oil, garlic, lemon zest, salt, and pepper in a small bowl.",
                        "Brush salmon skin-side down with herb oil and top with lemon slices.",
                        "Bake for 14 minutes until the salmon flakes easily with a fork.",
                        "Rest for 2 minutes, scatter fresh dill on top, and serve warm.",
                    ),
                nutrition = RecipeNutrition(370.0, 35.0, 3.0, 24.0, 1.0, 1.0, 480.0),
                rating = 4.9,
                reviews = 412,
            ),
            starter(
                id = 2L,
                title = "Chickpea Spinach Coconut Curry",
                description = "Creamy weeknight coconut curry with chickpeas, tomatoes, and spinach.",
                cuisine = "Indian",
                category = "Dinner",
                tags = listOf("vegetarian", "vegan", "quick", "one-pot"),
                prep = 10,
                cook = 18,
                servings = 4.0,
                ingredients =
                    listOf(
                        "1 tbsp neutral oil",
                        "1 yellow onion, diced",
                        "3 cloves garlic, minced",
                        "1 tbsp grated fresh ginger",
                        "2 tsp curry powder",
                        "2 cans chickpeas, drained",
                        "1 can diced tomatoes (400 g)",
                        "1 can coconut milk (400 ml)",
                        "3 cups baby spinach",
                    ),
                steps =
                    listOf(
                        "Sauté diced onion in oil over medium heat for 5 minutes until soft.",
                        "Stir in garlic, ginger, and curry powder and cook for 1 minute.",
                        "Add chickpeas, tomatoes, and coconut milk, then simmer for 12 minutes.",
                        "Fold in baby spinach for 2 minutes until wilted and serve over rice.",
                    ),
                nutrition = RecipeNutrition(390.0, 13.0, 38.0, 21.0, 10.0, 7.0, 620.0),
                rating = 4.8,
                reviews = 528,
            ),
            starter(
                id = 3L,
                title = "High-Protein Greek Yogurt Berry Bowl",
                description = "Thick Greek yogurt topped with oats, chia seeds, berries, and honey.",
                cuisine = "American",
                category = "Breakfast",
                tags = listOf("vegetarian", "quick", "high-protein", "no-cook"),
                prep = 5,
                cook = 0,
                servings = 1.0,
                ingredients =
                    listOf(
                        "1 1/2 cups plain nonfat Greek yogurt",
                        "1/2 cup mixed berries",
                        "1/4 cup rolled oats",
                        "1 tbsp chia seeds",
                        "2 tbsp chopped almonds",
                        "1 tbsp honey",
                    ),
                steps =
                    listOf(
                        "Spoon Greek yogurt into a chilled bowl.",
                        "Top with berries, oats, chia seeds, and chopped almonds.",
                        "Drizzle honey over the top and enjoy immediately.",
                    ),
                nutrition = RecipeNutrition(415.0, 36.0, 46.0, 10.5, 8.5, 24.0, 120.0),
                rating = 4.7,
                reviews = 195,
            ),
            starter(
                id = 4L,
                title = "Garlic Parmesan Spaghetti Aglio e Olio",
                description = "Classic Roman pantry pasta with golden garlic and chili flakes.",
                cuisine = "Italian",
                category = "Dinner",
                tags = listOf("vegetarian", "quick", "pasta"),
                prep = 5,
                cook = 15,
                servings = 2.0,
                ingredients =
                    listOf(
                        "225 g spaghetti",
                        "1/4 cup extra-virgin olive oil",
                        "5 cloves garlic, thinly sliced",
                        "1/2 tsp red pepper flakes",
                        "1/3 cup grated Parmesan cheese",
                        "1/4 cup fresh parsley, chopped",
                    ),
                steps =
                    listOf(
                        "Boil spaghetti in salted water for 9 minutes, reserving 1 cup pasta water.",
                        "Cook sliced garlic and chili flakes in olive oil for 3 minutes until gold.",
                        "Toss pasta with half a cup of pasta water for 2 minutes until silky.",
                        "Fold in Parmesan and parsley off the heat and serve immediately.",
                    ),
                nutrition = RecipeNutrition(560.0, 19.0, 74.0, 21.0, 3.5, 2.5, 540.0),
                rating = 4.8,
                reviews = 640,
            ),
            starter(
                id = 5L,
                title = "Seared Chicken Burrito Bowl",
                description = "Cumin-lime chicken breast over rice, black beans, corn, and avocado.",
                cuisine = "Mexican",
                category = "Lunch",
                tags = listOf("high-protein", "meal-prep", "gluten-free"),
                prep = 12,
                cook = 18,
                servings = 2.0,
                ingredients =
                    listOf(
                        "340 g boneless chicken breast",
                        "1 tbsp olive oil",
                        "1 tsp chili powder",
                        "1 tsp ground cumin",
                        "1 cup cooked brown rice",
                        "1 cup black beans, rinsed",
                        "1/2 cup corn kernels",
                        "1/2 avocado, sliced",
                        "1 lime, juiced",
                    ),
                steps =
                    listOf(
                        "Rub chicken with olive oil, chili powder, cumin, and salt.",
                        "Sear in a hot skillet for 6 minutes per side until cooked through.",
                        "Rest chicken for 5 minutes on a cutting board, then slice thinly.",
                        "Assemble bowls with rice, beans, corn, chicken, avocado, and lime juice.",
                    ),
                nutrition = RecipeNutrition(545.0, 48.0, 51.0, 17.0, 11.0, 3.0, 590.0),
                rating = 4.9,
                reviews = 389,
            ),
            starter(
                id = 6L,
                title = "Crispy Sesame Ginger Tofu Stir-Fry",
                description = "Golden pan-seared tofu with broccoli, bell pepper, and ginger glaze.",
                cuisine = "Japanese",
                category = "Dinner",
                tags = listOf("vegetarian", "vegan", "quick", "stir-fry"),
                prep = 10,
                cook = 15,
                servings = 2.0,
                ingredients =
                    listOf(
                        "350 g extra-firm tofu, cubed",
                        "1 tbsp cornstarch",
                        "1 tbsp toasted sesame oil",
                        "2 cups broccoli florets",
                        "1 red bell pepper, sliced",
                        "3 tbsp low-sodium soy sauce",
                        "1 tbsp rice vinegar",
                        "1 tbsp maple syrup",
                        "1 tbsp minced fresh ginger",
                    ),
                steps =
                    listOf(
                        "Toss tofu cubes with cornstarch until lightly coated.",
                        "Sear tofu in sesame oil for 8 minutes until crisp on all sides.",
                        "Stir-fry broccoli and bell pepper for 4 minutes until crisp-tender.",
                        "Pour in whisked soy, vinegar, maple, and ginger and cook for 2 minutes.",
                    ),
                nutrition = RecipeNutrition(365.0, 23.0, 29.0, 18.0, 6.0, 9.5, 820.0),
                rating = 4.7,
                reviews = 274,
            ),
            starter(
                id = 7L,
                title = "Thai Basil Turkey Skillet",
                description = "Savory ground turkey stir-fried with garlic, chili, and fresh basil.",
                cuisine = "Thai",
                category = "Dinner",
                tags = listOf("quick", "high-protein", "stir-fry"),
                prep = 6,
                cook = 12,
                servings = 2.0,
                ingredients =
                    listOf(
                        "400 g lean ground turkey",
                        "1 tbsp neutral oil",
                        "4 cloves garlic, minced",
                        "1 red chili, sliced",
                        "2 tbsp soy sauce",
                        "1 tbsp fish sauce",
                        "1 tsp brown sugar",
                        "1 cup fresh basil leaves",
                    ),
                steps =
                    listOf(
                        "Stir-fry garlic and chili in oil over high heat for 30 seconds.",
                        "Add ground turkey and cook for 7 minutes until browned and crisp.",
                        "Add soy sauce, fish sauce, and brown sugar and glaze for 2 minutes.",
                        "Fold in fresh basil off the heat until wilted and serve over rice.",
                    ),
                nutrition = RecipeNutrition(350.0, 42.0, 7.0, 17.0, 1.0, 3.5, 1120.0),
                rating = 4.9,
                reviews = 264,
            ),
            starter(
                id = 8L,
                title = "Hearty Red Lentil Vegetable Soup",
                description = "Warming spiced red lentil soup with carrots, celery, and lemon.",
                cuisine = "Mediterranean",
                category = "Lunch",
                tags = listOf("vegetarian", "vegan", "soup", "high-fiber"),
                prep = 10,
                cook = 25,
                servings = 4.0,
                ingredients =
                    listOf(
                        "1 tbsp olive oil",
                        "1 onion, chopped",
                        "2 carrots, diced",
                        "2 stalks celery, diced",
                        "3 cloves garlic, minced",
                        "1 cup dry red lentils, rinsed",
                        "4 cups vegetable broth",
                        "1 tsp ground cumin",
                        "1 lemon, juiced",
                    ),
                steps =
                    listOf(
                        "Sauté onion, carrots, and celery in olive oil for 6 minutes.",
                        "Stir in garlic and cumin for 1 minute until fragrant.",
                        "Add red lentils and broth, then simmer for 20 minutes until creamy.",
                        "Finish with fresh lemon juice and serve warm.",
                    ),
                nutrition = RecipeNutrition(245.0, 13.5, 40.0, 4.0, 9.0, 5.5, 580.0),
                rating = 4.8,
                reviews = 418,
            ),
        )

    /** Looks up a built-in starter recipe by its raw numeric [id]. */
    fun findById(id: Long): RecipeItem? = ALL.firstOrNull { it.rawId == id }

    @Suppress("LongParameterList")
    private fun starter(
        id: Long,
        title: String,
        description: String,
        cuisine: String,
        category: String,
        tags: List<String>,
        prep: Int,
        cook: Int,
        servings: Double,
        ingredients: List<String>,
        steps: List<String>,
        nutrition: RecipeNutrition,
        rating: Double,
        reviews: Int,
    ): RecipeItem =
        RecipeItem(
            key = RecipeItem.starterKey(id),
            sourceKind = RecipeSourceKind.STARTER,
            rawId = id,
            title = title,
            description = description,
            cuisine = cuisine,
            category = category,
            tags = tags,
            prepMinutes = prep,
            cookMinutes = cook,
            totalMinutes = prep + cook,
            servings = servings,
            ingredients = ingredients,
            steps = steps,
            nutrition = nutrition,
            catalogRating = rating,
            reviewCount = reviews,
        )
}
