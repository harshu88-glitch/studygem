package ai.antigem.data.study

/**
 * Built-in curated JEE / NEET multi-subject question bank (Physics, Chemistry, Maths, Biology)
 * covering MCQ & Integer/Numerical items with difficulty tags (1=Easy, 2=Medium, 3=Hard).
 * Ensures all 3 Exam Modes and automated Paper Prediction ALWAYS have real questions ready
 * offline — even before the student imports custom sets from Tutor Chat.
 */
object StudyQuestionBank {
    data class TaggedQuestion(val question: MockQuestion, val difficulty: Int)

    fun forExam(exam: String, subjectFilter: String? = null): List<MockQuestion> {
        val base = allTagged(exam)
        val filtered = if (subjectFilter.isNullOrBlank() || subjectFilter.equals("Full Syllabus", true)) {
            base
        } else {
            base.filter { it.question.subject.equals(subjectFilter, true) }.ifEmpty { base }
        }
        return filtered.map { it.question }
    }

    fun allTagged(exam: String = "JEE"): List<TaggedQuestion> {
        val thirdIsBio = exam.equals("NEET", ignoreCase = true)
        val physics = listOf(
            TaggedQuestion(MockQuestion(subject = "Physics", topic = "Kinematics", type = MockQuestionType.MCQ,
                question = "A particle starts from rest with uniform acceleration \u0024a = 2\\,\\text{m/s}^2\u0024. Distance covered in the 5th second is:",
                options = listOf("9 m", "10 m", "25 m", "18 m"), correctIndex = 0,
                explanation = "\u0024s_n = u + \\frac{a}{2}(2n-1) = 0 + 1(9) = 9\\,\\text{m}\u0024."), 1),
            TaggedQuestion(MockQuestion(subject = "Physics", topic = "Laws of Motion", type = MockQuestionType.MCQ,
                question = "A block of mass m slides down a smooth movable wedge of mass M on a smooth horizontal floor. Which statement about the normal force N is TRUE?",
                options = listOf("N < mg cos θ", "N = mg cos θ", "N = mg sec θ", "N = (M+m)g cos θ"), correctIndex = 0,
                explanation = "Because the wedge recoils horizontally, the block gains a downward component of acceleration relative to ground, reducing N below mg cos θ."), 3),
            TaggedQuestion(MockQuestion(subject = "Physics", topic = "Work, Energy & Power", type = MockQuestionType.INTEGER,
                question = "A 2 kg block moves at 3 m/s. Enter its kinetic energy in Joules (integer):",
                integerAnswer = "9",
                explanation = "\u0024KE = \\frac{1}{2}mv^2 = \\frac{1}{2}(2)(9) = 9\\,\\text{J}\u0024."), 1),
            TaggedQuestion(MockQuestion(subject = "Physics", topic = "Rotational Motion", type = MockQuestionType.MCQ,
                question = "A solid sphere rolls purely down a fixed incline of angle θ. What is the work done by static friction on the sphere?",
                options = listOf("Zero", "Positive", "Negative", "Depends on μ"), correctIndex = 0,
                explanation = "In pure rolling on a fixed surface, the instantaneous point of contact has zero velocity, so static friction does zero work."), 2),
            TaggedQuestion(MockQuestion(subject = "Physics", topic = "Electrostatics", type = MockQuestionType.MCQ,
                question = "In Gauss's Law \u0024\\oint \\vec{E}\\cdot d\\vec{A} = q_{\\text{in}}/\\varepsilon_0\u0024, a charge placed OUTSIDE the Gaussian surface affects:",
                options = listOf("Electric field E on surface, NOT net flux", "Net flux only", "Neither E nor flux", "Both E and net flux equally"), correctIndex = 0,
                explanation = "External charges contribute zero net flux through a closed surface, yet still change the local electric field E at every point."), 2),
            TaggedQuestion(MockQuestion(subject = "Physics", topic = "Current Electricity", type = MockQuestionType.INTEGER,
                question = "Two resistors of 6 Ω and 3 Ω are connected in parallel. Enter their equivalent resistance in Ω (integer):",
                integerAnswer = "2",
                explanation = "\u0024R_{eq} = \\frac{6 \\times 3}{6 + 3} = 2\\,\\Omega\u0024."), 1),
            TaggedQuestion(MockQuestion(subject = "Physics", topic = "Modern Physics", type = MockQuestionType.MCQ,
                question = "If the frequency of incident light in the photoelectric effect is doubled (above threshold), the stopping potential:",
                options = listOf("Increases to MORE than double", "Exactly doubles", "Remains unchanged", "Becomes half"), correctIndex = 0,
                explanation = "\u0024eV_s' = 2h\\nu - \\phi = 2(h\\nu - \\phi) + \\phi > 2eV_s\u0024."), 3)
        )

        val chemistry = listOf(
            TaggedQuestion(MockQuestion(subject = "Chemistry", topic = "Mole Concept", type = MockQuestionType.MCQ,
                question = "Moles of \u0024\\ce{O2}\u0024 needed for complete combustion of 2 moles of \u0024\\ce{H2}\u0024:",
                options = listOf("1 mol", "2 mol", "0.5 mol", "4 mol"), correctIndex = 0,
                explanation = "\u0024\\ce{2H2 + O2 -> 2H2O}\u0024 → 2 mol \u0024\\ce{H2}\u0024 needs 1 mol \u0024\\ce{O2}\u0024."), 1),
            TaggedQuestion(MockQuestion(subject = "Chemistry", topic = "Atomic Structure", type = MockQuestionType.INTEGER,
                question = "Maximum number of electrons in the n = 2 shell (integer):",
                integerAnswer = "8",
                explanation = "\u00242n^2 = 2(4) = 8\u0024 electrons."), 1),
            TaggedQuestion(MockQuestion(subject = "Chemistry", topic = "Chemical Bonding", type = MockQuestionType.MCQ,
                question = "According to MOT, which species has the HIGHEST bond order?",
                options = listOf("N₂", "O₂", "O₂⁻", "F₂"), correctIndex = 0,
                explanation = "Bond orders: N₂ = 3, O₂ = 2, O₂⁻ = 1.5, F₂ = 1."), 2),
            TaggedQuestion(MockQuestion(subject = "Chemistry", topic = "GOC & Isomerism", type = MockQuestionType.MCQ,
                question = "Which alkene exhibits Geometrical (cis-trans / E-Z) Isomerism?",
                options = listOf("But-2-ene", "But-1-ene", "Propene", "2-Methylpropene"), correctIndex = 0,
                explanation = "Each sp² carbon of But-2-ene carries two different groups (H and CH₃)."), 2),
            TaggedQuestion(MockQuestion(subject = "Chemistry", topic = "Hydrocarbons", type = MockQuestionType.MCQ,
                question = "Peroxide (Kharasch / anti-Markovnikov) effect works ONLY with:",
                options = listOf("HBr", "HCl", "HI", "All HX equally"), correctIndex = 0,
                explanation = "Only HBr has both radical propagation steps exothermic."), 2),
            TaggedQuestion(MockQuestion(subject = "Chemistry", topic = "Thermodynamics", type = MockQuestionType.MCQ,
                question = "At chemical equilibrium under constant T and P, which condition is ALWAYS true?",
                options = listOf("ΔG = 0", "ΔG° = 0", "ΔH = 0", "ΔS = 0"), correctIndex = 0,
                explanation = "Equilibrium means ΔG = 0; ΔG° = −RT ln K is zero only when K = 1."), 3)
        )

        val maths = listOf(
            TaggedQuestion(MockQuestion(subject = "Mathematics", topic = "Quadratic Equations", type = MockQuestionType.MCQ,
                question = "Sum of the roots of \u00242x^2 - 7x + 3 = 0\u0024 is:",
                options = listOf("7/2", "-7/2", "3/2", "7"), correctIndex = 0,
                explanation = "By Vieta's formulas, sum of roots = \u0024-b/a = 7/2\u0024."), 1),
            TaggedQuestion(MockQuestion(subject = "Mathematics", topic = "Limits & Continuity", type = MockQuestionType.INTEGER,
                question = "Evaluate \u0024\\lim_{x \\to 0} \\frac{\\sin 5x}{x}\u0024 (integer):",
                integerAnswer = "5",
                explanation = "\u00245 \\cdot \\lim_{x \\to 0} \\frac{\\sin 5x}{5x} = 5\u0024."), 1),
            TaggedQuestion(MockQuestion(subject = "Mathematics", topic = "Integration", type = MockQuestionType.MCQ,
                question = "What is \u0024\\int_{-\\pi/2}^{\\pi/2} \\sin^3(x)\\,dx\u0024?",
                options = listOf("0", "2/3", "1", "−2/3"), correctIndex = 0,
                explanation = "\u0024\\sin^3(x)\u0024 is an odd function integrated over a symmetric interval [-a, a], so the integral is 0."), 2),
            TaggedQuestion(MockQuestion(subject = "Mathematics", topic = "Probability & Matrices", type = MockQuestionType.MCQ,
                question = "If A is a 3×3 matrix with |A| = 4, what is |adj(A)|?",
                options = listOf("16", "4", "64", "12"), correctIndex = 0,
                explanation = "\u0024|\\text{adj}(A)| = |A|^{n-1} = 4^{3-1} = 16\u0024."), 2),
            TaggedQuestion(MockQuestion(subject = "Mathematics", topic = "Vectors & 3D", type = MockQuestionType.MCQ,
                question = "If \u0024\\vec{a} \\perp \\vec{b}\u0024 and both are non-zero, then \u0024\\vec{a} \\cdot \\vec{b}\u0024 equals:",
                options = listOf("0", "|a||b|", "1", "-1"), correctIndex = 0,
                explanation = "cos 90° = 0, so dot product of perpendicular vectors is 0."), 1)
        )

        val biology = listOf(
            TaggedQuestion(MockQuestion(subject = "Biology", topic = "Cell: Unit of Life", type = MockQuestionType.MCQ,
                question = "Which organelle contains its own circular DNA and 70S ribosomes?",
                options = listOf("Mitochondria", "Golgi apparatus", "Lysosome", "Peroxisome"), correctIndex = 0,
                explanation = "Mitochondria (and chloroplasts) are semi-autonomous organelles with 70S ribosomes."), 1),
            TaggedQuestion(MockQuestion(subject = "Biology", topic = "Biomolecules", type = MockQuestionType.MCQ,
                question = "Which is a non-reducing disaccharide?",
                options = listOf("Sucrose", "Maltose", "Lactose", "Glucose"), correctIndex = 0,
                explanation = "In sucrose, both anomeric carbons (C1 of glucose and C2 of fructose) form the glycosidic bond."), 2),
            TaggedQuestion(MockQuestion(subject = "Biology", topic = "Molecular Basis of Inheritance", type = MockQuestionType.MCQ,
                question = "During DNA replication, Okazaki fragments are synthesized on which strand?",
                options = listOf("Lagging strand (3'→5' template)", "Leading strand", "Both strands", "RNA template"), correctIndex = 0,
                explanation = "DNA polymerase only adds nucleotides 5'→3', causing discontinuous synthesis on the lagging strand."), 2),
            TaggedQuestion(MockQuestion(subject = "Biology", topic = "Human Physiology", type = MockQuestionType.MCQ,
                question = "Which hormone triggers the release of bile from the gallbladder?",
                options = listOf("CCK (Cholecystokinin)", "Gastrin", "Secretin", "Insulin"), correctIndex = 0,
                explanation = "CCK stimulates gallbladder contraction and pancreatic enzyme secretion."), 2)
        )

        return if (thirdIsBio) physics + chemistry + biology else physics + chemistry + maths
    }
}
