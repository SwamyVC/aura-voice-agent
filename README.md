# 🤖 Aura Voice AI

<p align="center">
  <img src="assets/aura-voice-ai-banner.png" alt="Aura Voice AI Banner" width="100%">
</p>

<h3 align="center">Your Intelligent AI Assistant — Beyond Voice Commands.</h3>

<p align="center">
  An AI-powered Android voice assistant inspired by JARVIS, designed for intelligent conversations, autonomous task execution, persistent memory, and multi-agent collaboration.
</p>

<p align="center">
  <img src="https://img.shields.io/badge/Platform-Android-green?style=for-the-badge&logo=android" alt="Android">
  <img src="https://img.shields.io/badge/Language-Kotlin-purple?style=for-the-badge&logo=kotlin" alt="Kotlin">
  <img src="https://img.shields.io/badge/UI-Jetpack%20Compose-blue?style=for-the-badge" alt="Jetpack Compose">
  <img src="https://img.shields.io/badge/AI-Google%20Gemini-orange?style=for-the-badge" alt="Gemini AI">
  <img src="https://img.shields.io/badge/License-MIT-yellow?style=for-the-badge" alt="MIT License">
</p>

---

## 📌 About the Project

**Aura Voice AI** is a JARVIS-inspired intelligent personal assistant developed for Android using Kotlin and Jetpack Compose.

The project combines voice recognition, generative AI, persistent memory, and a structured multi-agent architecture to create an assistant capable of understanding user requests and helping complete complex tasks.

Unlike a basic voice assistant that only responds to commands, Aura Voice AI is designed to understand context, plan tasks, use registered tools, remember useful information, and verify actions.

The main objective is to build a smarter, more natural, and personalized AI assistant.

## ✨ Key Features

### 🎙️ 1. Intelligent Voice Assistant
- Voice-based interaction.
- Speech-to-text processing.
- AI-generated voice responses.
- Text-to-speech functionality.
- English, Hindi, and Kannada language support.
- Audio processing and transcript handling.

### 🧠 2. Gemini AI Integration
- Google Gemini-powered conversations.
- Context-aware responses.
- Intelligent question answering.
- Adaptive reasoning based on task complexity.
- AI-assisted research and problem-solving.

### 🤖 3. Multi-Agent AI System

Aura Voice AI uses specialized agents to organize and execute different tasks.

| Agent | Responsibility |
|---|---|
| Planning Agent | Understands requests and creates execution plans |
| Research Agent | Collects and processes information |
| Memory Agent | Retrieves and manages stored memories |
| Coding Agent | Assists with programming-related tasks |
| Verification Agent | Checks execution results |

**Agent capabilities:**
- Structured task planning.
- DAG-based execution workflows.
- Parallel execution of independent tasks.
- Tool registry with registered tools.
- Validation before sensitive operations.
- Bounded self-verification.

### 💾 4. Advanced Memory System
- Persistent memory using Room Database.
- Context-aware memory retrieval.
- Duplicate memory detection.
- Confidence-based memory ranking.
- Memory source tracking.
- Multilingual memory support.
- Contradiction detection.
- Memory management interface.

### 🌐 5. Web Research
- Web information retrieval.
- Wikipedia integration.
- Multilingual research fallback.
- Weather information through Open-Meteo.
- Research assistance for user queries.

### 📱 6. Android System Integration
- Battery monitoring.
- Storage information.
- RAM and system telemetry.
- Network information.
- Android-supported intents and system actions.
- Image and document analysis.
- Reminders and task management.

### 🔐 7. Security and Reliability
- Sensitive-action approval workflow.
- Input and parameter validation.
- Prompt-injection detection for untrusted content.
- Audit logging.
- Error handling and retry mechanisms.
- API credential protection.
- Action verification.

---

## 🏗️ System Architecture

```text
                    AURA VOICE AI
                          |
              +-----------+-----------+
              |                       |
        User Interaction        Voice Interface
              |                       |
        Text Commands            Speech Recognition
              |                       |
              +-----------+-----------+
                          |
                   Gemini AI Service
                          |
                Agent Orchestrator
                          |
                  Planning Agent
                          |
                  Task Execution
                          |
             +------------+------------+
             |            |            |
         Research      Memory       Coding
          Agent        Agent        Agent
             |            |            |
             +------------+------------+
                          |
                    Tool Registry
                          |
                  Verification Agent
                          |
               Approval / Validation
                          |
                  Final Response
                          |
                 Text-to-Speech
```

## 🛠️ Technology Stack

| Technology | Usage |
|---|---|
| Kotlin | Android application development |
| Jetpack Compose | Modern Android user interface |
| Google Gemini AI | Generative AI and reasoning |
| Android SpeechRecognizer | Voice recognition |
| Android TextToSpeech | Spoken responses |
| AudioRecord | Audio recording |
| Room Database | Persistent local storage |
| Kotlin Coroutines | Asynchronous task execution |
| OkHttp | HTTP communication |
| MVVM | Application architecture |

## 📂 Project Structure

The following is a conceptual overview of the main application components. Exact package paths may differ in the source code.

```text
Aura-Voice-AI/
│
├── app/
│   └── src/
│       ├── main/
│       │   ├── java/
│       │   │   └── .../
│       │   │       ├── ai/
│       │   │       │   ├── GeminiService.kt
│       │   │       │   └── WebResearchService.kt
│       │   │       │
│       │   │       ├── agents/
│       │   │       │   ├── AgentContracts.kt
│       │   │       │   ├── SpecializedAgents.kt
│       │   │       │   └── AgentOrchestrator.kt
│       │   │       │
│       │   │       ├── memory/
│       │   │       │   └── AuraRepository.kt
│       │   │       │
│       │   │       ├── database/
│       │   │       │   ├── AuraDatabase.kt
│       │   │       │   └── Entities.kt
│       │   │       │
│       │   │       ├── voice/
│       │   │       │   ├── SpeechRecognizerHelper.kt
│       │   │       │   └── AudioRecorderHelper.kt
│       │   │       │
│       │   │       └── ui/
│       │   │
│       │   └── AndroidManifest.xml
│       │
│       └── test/
│
├── assets/
│   └── aura-voice-ai-banner.png
│
├── README.md
├── LICENSE
└── .gitignore
```

## ⚙️ Installation and Setup

### Prerequisites

- Android Studio.
- Kotlin development environment.
- Android SDK.
- Compatible JDK and Gradle versions.
- Android emulator or physical Android device.
- Google Gemini API access.

### Step 1: Clone the Repository

```bash
git clone https://github.com/YOUR-USERNAME/aura-voice-ai.git
```

### Step 2: Open the Project

1. Open Android Studio.
2. Select **Open Project**.
3. Choose the cloned `aura-voice-ai` folder.
4. Wait for Gradle synchronization.

### Step 3: Configure Gemini API

1. Obtain an API key from Google AI Studio.
2. Configure it using the project's supported secret configuration.
3. Never upload API keys or credentials to GitHub.
4. Verify that the configured Gemini model is available to your account.

For production deployment, use a secure backend to protect provider credentials rather than embedding a permanent API key in the APK.

### Step 4: Run the Application

1. Connect an Android device or start an emulator.
2. Enable the required microphone and other permissions.
3. Build the project.
4. Run the application from Android Studio.

---

## 🔒 Permissions and Privacy

Aura Voice AI may require Android permissions depending on the features being used.

- Microphone: Voice input and audio recording.
- Internet: Gemini AI and web research.
- Notifications: Reminders and notifications.
- Media access: User-selected images and documents.

Permissions should be requested only when needed. User data and API credentials should be handled securely.

## 🧪 Testing and Evaluation

The project includes automated tests for important application components.

Areas covered include:

- Speech transcript processing.
- Intent recognition.
- Memory management.
- Agent execution and validation.
- Security checks.
- API communication.
- Retry and timeout handling.

Real-world evaluation should also include:
- Live microphone recognition accuracy.
- Actual Gemini API response time.
- Voice response quality.
- Android device compatibility.
- End-to-end task execution.

## 🚀 Future Enhancements

- More reliable wake-word detection.
- Continuous natural voice conversations.
- Improved speech recognition accuracy.
- Advanced Android automation.
- Long-running autonomous workflows.
- Expanded AI tool integrations.
- Improved offline functionality.
- Advanced multimodal interactions.
- Better personalized memory.
- Smart home and IoT integration.

## 🎯 Project Vision

The long-term vision of Aura Voice AI is to create an intelligent personal assistant that can:

- Understand natural human language.
- Communicate naturally through voice and text.
- Remember useful user information.
- Plan and execute multi-step tasks.
- Collaborate through specialized AI agents.
- Research information from the web.
- Assist with everyday productivity.
- Verify actions before reporting completion.

## 👨‍💻 Developer

**Project:** Aura Voice AI  
**Category:** Artificial Intelligence / Android Development  
**Platform:** Android  
**Primary Language:** Kotlin  
**AI Integration:** Google Gemini

Developed as an exploration of intelligent voice assistance, multi-agent AI systems, and Android automation.

## 📄 License

This project is licensed under the **MIT License**.

See the [LICENSE](LICENSE) file for details.

---

## ⭐ Support the Project

If you find Aura Voice AI interesting:

- ⭐ Star this repository.
- 🍴 Fork the project.
- 🐛 Report issues.
- 💡 Suggest new features.
- 🤝 Contribute improvements.

<p align="center">
  <b>Aura Voice AI</b><br>
  <i>Think Smarter. Speak Naturally. Act Intelligently.</i>
</p>
